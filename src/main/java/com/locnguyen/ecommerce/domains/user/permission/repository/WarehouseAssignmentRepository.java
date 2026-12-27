package com.locnguyen.ecommerce.domains.user.permission.repository;

import com.locnguyen.ecommerce.domains.user.permission.WarehouseAssignment;
import com.locnguyen.ecommerce.domains.user.permission.WarehouseAssignment.Kind;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class WarehouseAssignmentRepository {

    private static final String SELECT = "SELECT user_id, warehouse_id, kind FROM staff_warehouse_assignments";

    private final JdbcClient jdbc;

    public List<WarehouseAssignment> findForUser(UUID userId) {
        return jdbc.sql(SELECT + " WHERE user_id = :id ORDER BY warehouse_id")
                .param("id", userId.toString()).query(this::assignment).list();
    }

    public List<WarehouseAssignment> findForWarehouse(UUID warehouseId) {
        return jdbc.sql(SELECT + " WHERE warehouse_id = :id ORDER BY user_id")
                .param("id", warehouseId.toString()).query(this::assignment).list();
    }

    private WarehouseAssignment assignment(ResultSet row, int index) throws SQLException {
        return new WarehouseAssignment(UUID.fromString(row.getString("user_id")),
                UUID.fromString(row.getString("warehouse_id")), Kind.valueOf(row.getString("kind")));
    }

    public void insert(WarehouseAssignment assignment) {
        jdbc.sql("""
                INSERT INTO staff_warehouse_assignments (user_id, warehouse_id, kind)
                VALUES (:user, :warehouse, :kind)
                """).param("user", assignment.userId().toString())
                .param("warehouse", assignment.warehouseId().toString())
                .param("kind", assignment.kind().name()).update();
    }

    public void delete(WarehouseAssignment assignment) {
        jdbc.sql("""
                DELETE FROM staff_warehouse_assignments WHERE user_id = :user AND warehouse_id = :warehouse
                """).param("user", assignment.userId().toString())
                .param("warehouse", assignment.warehouseId().toString()).update();
    }
}
