package com.locnguyen.ecommerce.domains.customer.loyalty.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyCommandRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class LoyaltyCommands {
    private static final int ATTEMPTS = 3;
    private final LoyaltyCommandRepository repository;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    public LoyaltyCommands(LoyaltyCommandRepository repository, ObjectMapper json, PlatformTransactionManager manager) {
        this.repository = repository;
        this.json = json;
        this.tx = new TransactionTemplate(manager);
        this.tx.setTimeout(15);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public <T> T run(UUID actor, String action, String key, Object payload, Class<T> responseType, Supplier<T> body) {
        return runAuthorized(actor, action, key, payload, responseType, () -> { }, body);
    }

    /** Rechecks authority inside the transaction, before returning a stored response as well as on first execution. */
    public <T> T runAuthorized(UUID actor, String action, String key, Object payload, Class<T> responseType,
            Runnable authorize, Supplier<T> body) {
        if (key == null || key.isBlank()) {
            throw new AppException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED);
        }
        if (key.length() > 100) {
            throw new AppException(ErrorCode.IDEMPOTENCY_KEY_TOO_LONG);
        }
        byte[] hash = hash(payload);
        for (int attempt = 1; ; attempt++) {
            try {
                Outcome<T> outcome = tx.execute(transaction -> execute(actor, action, key, hash, responseType, authorize, body));
                if (outcome.error() != null) {
                    throw outcome.error();
                }
                return outcome.value();
            } catch (PessimisticLockingFailureException failure) {
                if (attempt == ATTEMPTS) {
                    throw new AppException(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS, failure);
                }
            }
        }
    }

    private <T> Outcome<T> execute(UUID actor, String action, String key, byte[] hash,
            Class<T> responseType, Runnable authorize, Supplier<T> body) {
        var stored = repository.begin(actor, action, key, hash);
        authorize.run();
        if (!Arrays.equals(hash, stored.hash())) {
            throw new AppException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
        }
        if (stored.errorCode() != null) {
            return new Outcome<>(null, new AppException(ErrorCode.valueOf(stored.errorCode()), stored.errorMessage()));
        }
        if (stored.response() != null) {
            return new Outcome<>(decode(stored.response(), responseType), null);
        }
        try {
            T value = body.get();
            repository.finish(actor, action, key, encode(value), null, null);
            return new Outcome<>(value, null);
        } catch (Rejection rejection) {
            var error = rejection.error;
            repository.finish(actor, action, key, null, error.getErrorCode().name(), error.getMessage());
            return new Outcome<>(null, error);
        }
    }

    // Use only during pre-write validation. All failures after business writes roll back the command.
    static Rejection reject(ErrorCode code) {
        return new Rejection(new AppException(code));
    }

    static Rejection reject(ErrorCode code, String message) {
        return new Rejection(new AppException(code, message));
    }

    String encode(Object payload) {
        try {
            return json.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not serialize Loyalty data", ex);
        }
    }

    <T> T decode(String payload, Class<T> type) {
        try {
            return json.readValue(payload, type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not deserialize Loyalty data", ex);
        }
    }

    private byte[] hash(Object payload) {
        JsonNode tree = json.valueToTree(payload);
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(encode(canonical(tree)).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private JsonNode canonical(JsonNode tree) {
        if (tree.isObject()) {
            Map<String, JsonNode> sorted = new TreeMap<>();
            tree.fields().forEachRemaining(entry -> sorted.put(entry.getKey(), canonical(entry.getValue())));
            return json.createObjectNode().setAll(sorted);
        }
        if (tree.isArray()) {
            var array = json.createArrayNode();
            tree.forEach(value -> array.add(canonical(value)));
            return array;
        }
        return tree;
    }

    static final class Rejection extends RuntimeException {
        private final AppException error;

        private Rejection(AppException error) {
            super(error);
            this.error = error;
        }
    }

    record Outcome<T>(T value, AppException error) {}
}
