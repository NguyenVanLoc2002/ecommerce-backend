package com.locnguyen.ecommerce.domains.storedasset.service;

import com.locnguyen.ecommerce.common.config.AppProperties;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetScope;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AssetDownloadTickets {
    private static final long TTL_SECONDS = 60;
    private final AppProperties config;

    public record Ticket(String url, Instant expiresAt) {
        @Override
        public String toString() {
            return "Ticket[expiresAt=" + expiresAt + "]";
        }
    }

    public Ticket issue(AssetScope scope, UUID assetId, String authorizedPath) {
        long expiry = Instant.now().getEpochSecond() + TTL_SECONDS;
        String signature = Base64.getUrlEncoder().withoutPadding().encodeToString(mac(scope, assetId, expiry));
        return new Ticket(authorizedPath + "?ticket=" + expiry + "." + signature, Instant.ofEpochSecond(expiry));
    }

    public void requireValid(AssetScope scope, UUID assetId, String ticket) {
        try {
            if (ticket.length() > 80) throw new IllegalArgumentException();
            String[] parts = ticket.split("\\.", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            long expiry = Long.parseLong(parts[0]);
            long now = Instant.now().getEpochSecond();
            if (expiry <= now || expiry > now + TTL_SECONDS
                    || !MessageDigest.isEqual(mac(scope, assetId, expiry), Base64.getUrlDecoder().decode(parts[1]))) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new AppException(ErrorCode.STORAGE_OBJECT_NOT_FOUND);
        }
    }

    private byte[] mac(AssetScope scope, UUID asset, long expiry) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(config.getJwt().getSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String claim = "private-asset-download-v1|" + scope.purpose() + "|" + scope.subjectId() + "|"
                    + scope.actorId() + "|" + scope.administrator() + "|" + asset + "|" + expiry;
            return mac.doFinal(claim.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Private asset ticket signing unavailable", e);
        }
    }
}
