package com.locnguyen.ecommerce.domains.customer.loyalty.repository;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class LoyaltyCommandRepository {
    private final JdbcClient jdbc;

    public Stored begin(UUID actor, String action, String key, byte[] hash) {
        bind("""
                INSERT INTO loyalty_commands (actor_id, action, command_key, payload_hash, created_at)
                VALUES (:actor, :action, :key, :hash, UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE actor_id = loyalty_commands.actor_id
                """, actor, action, key).param("hash", hash).update();

        return bind("""
                SELECT payload_hash, response, error_code, error_message FROM loyalty_commands
                WHERE actor_id = :actor AND action = :action AND command_key = :key FOR UPDATE
                """, actor, action, key).query((rs, row) -> new Stored(rs.getBytes("payload_hash"),
                rs.getString("response"), rs.getString("error_code"), rs.getString("error_message"))).single();
    }

    public void finish(UUID actor, String action, String key, String response, String code, String message) {
        bind("""
                UPDATE loyalty_commands SET response = :response, error_code = :code, error_message = :message
                WHERE actor_id = :actor AND action = :action AND command_key = :key
                """, actor, action, key).param("response", response).param("code", code)
                .param("message", message).update();
    }

    private JdbcClient.StatementSpec bind(String sql, UUID actor, String action, String key) {
        return jdbc.sql(sql).param("actor", actor.toString()).param("action", action)
                .param("key", key.getBytes(StandardCharsets.UTF_8));
    }

    public record Stored(byte[] hash, String response, String errorCode, String errorMessage) {}
}
