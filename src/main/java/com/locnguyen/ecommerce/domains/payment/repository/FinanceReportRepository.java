package com.locnguyen.ecommerce.domains.payment.repository;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

@Repository
@RequiredArgsConstructor
public class FinanceReportRepository {
    public static final int MAX_ROWS = 100_000;
    private final JdbcTemplate jdbc;
    // Historical eligibility intentionally ignores current terminal payment/order status.
    private static final String SUCCESS_REFERENCE = """
            t.status='SUCCESS' AND t.payment_id=p.id AND (
            (p.method='COD' AND t.reference_type='COD_COLLECTION')
            OR (p.method='ONLINE' AND t.reference_type IN ('CAPTURE','CALLBACK','WEBHOOK','LATE_SUCCESS_AFTER_CANCEL')))
            """;
    private static final String MATCHING_SUCCESS = SUCCESS_REFERENCE + """
             AND t.amount=p.amount AND t.method=p.method AND t.reference_id=o.order_code
            """;
    private static final String COLLECTION_PROOF = """
            p.paid_at IS NOT NULL AND p.amount>=0 AND p.amount=o.total_amount
            AND p.method=o.payment_method AND p.method IN ('COD','ONLINE')
            AND EXISTS (SELECT 1 FROM payment_transactions t WHERE
            """ + MATCHING_SUCCESS + """
            )
            AND NOT EXISTS (SELECT 1 FROM payment_transactions t WHERE
            """ + SUCCESS_REFERENCE + """
            AND NOT (t.amount=p.amount AND t.method=p.method AND t.reference_id <=> o.order_code))
            AND (p.method='COD' OR (SELECT COUNT(DISTINCT CONCAT(COALESCE(t.provider,''),':',COALESCE(t.provider_txn_id,'')))
             FROM payment_transactions t WHERE
            """ + MATCHING_SUCCESS + """
            ) <= 1)
            """;
    private static final String OBSERVED_COLLECTION = """
            (p.collection_recorded_at_utc_us IS NOT NULL OR p.paid_at IS NOT NULL
            OR p.status IN ('PAID','PARTIALLY_REFUNDED','REFUNDED')
            OR EXISTS (SELECT 1 FROM payment_transactions t WHERE
            """ + SUCCESS_REFERENCE + "))";
    private static final String REFUND_PROOF = """
            r.status='COMPLETED' AND r.refunded_at IS NOT NULL AND r.amount>0
            AND p.method=o.payment_method AND p.method IN ('COD','ONLINE')
            AND EXISTS (SELECT 1 FROM payment_transactions t WHERE t.payment_id=p.id
              AND t.status='REFUNDED' AND t.reference_type='REFUND' AND t.reference_id=r.refund_code
              AND t.amount=r.amount AND t.method=p.method)
            AND NOT EXISTS (SELECT 1 FROM payment_transactions t WHERE t.payment_id=p.id
              AND t.status='REFUNDED' AND t.reference_type='REFUND' AND t.reference_id=r.refund_code
              AND NOT (t.amount <=> r.amount AND t.method <=> p.method))
            """;
    public List<Row> rows(Filter f) {
        List<Row> all = new ArrayList<>();
        String method = f.method().name();
        append(all, query("""
             SELECT p.id,p.payment_code,o.order_code,p.method,p.amount,p.status,
             p.collection_recorded_at_utc_us AS recorded,p.collection_recorded_source AS source,
             (""" + COLLECTION_PROOF + """
             ) AS valid
             FROM payments p JOIN orders o ON o.id=p.order_id
             WHERE p.collection_recorded_at_utc_us>=? AND p.collection_recorded_at_utc_us<?
             """ + filter("p.method", f.method()) + " LIMIT ?", f, method, MAX_ROWS + 1, this::collection));
        append(all, query("""
             SELECT r.id,p.payment_code,o.order_code,r.refund_code,p.method,r.amount,r.status,
             r.completion_recorded_at_utc_us AS recorded,r.completion_recorded_source AS source,
             (""" + REFUND_PROOF + """
             ) AS valid
             FROM payment_refunds r JOIN payments p ON p.id=r.payment_id JOIN orders o ON o.id=p.order_id
             WHERE r.completion_recorded_at_utc_us>=? AND r.completion_recorded_at_utc_us<?
             """ + filter("p.method", f.method()) + " LIMIT ?", f, method, MAX_ROWS - all.size() + 1, this::refund));
        append(all, query("""
             SELECT o.id,o.order_code,o.payment_method AS method,o.total_amount AS amount,o.status,o.payment_status,
             o.creation_recorded_at_utc_us AS recorded,o.creation_recorded_source AS source,
             p.id AS payment_id,p.payment_code,p.status AS payment_record_status,
             (""" + COLLECTION_PROOF + """
             ) AS paid_proof,
             (""" + OBSERVED_COLLECTION + """
             ) AS paid_observed,
             p.amount AS payment_amount,p.method AS payment_method
             FROM orders o LEFT JOIN payments p ON p.order_id=o.id
             WHERE o.creation_recorded_at_utc_us>=? AND o.creation_recorded_at_utc_us<?
             """ + filter("o.payment_method", f.method()) + " LIMIT ?", f, method, MAX_ROWS - all.size() + 1, this::order));
        return all;
    }

    // Undated presence is a separate, bounded result; never report it as a missing count for a selected day.
    public List<Unknown> unknown(Filter f) {
        List<Unknown> result = new ArrayList<>();
        for (String method : f.method()==Method.ALL ? List.of("COD","ONLINE","EXCHANGE") : List.of(f.method().name())) {
            EnumSet<MetricKey> keys = EnumSet.noneOf(MetricKey.class);
            if (!method.equals("EXCHANGE")) {
                if (exists("""
                    SELECT EXISTS (SELECT 1 FROM payments p
                    WHERE p.collection_recorded_at_utc_us IS NULL AND p.method=? AND
                    """ + OBSERVED_COLLECTION + " LIMIT 1)", method)) {
                    keys.add(MetricKey.RECORDED_COLLECTED); keys.add(MetricKey.NET_RECORDED);
                }
                if (exists("""
                    SELECT EXISTS (SELECT 1 FROM payment_refunds r JOIN payments p ON p.id=r.payment_id
                    WHERE r.completion_recorded_at_utc_us IS NULL AND p.method=?
                    AND (r.status='COMPLETED' OR r.refunded_at IS NOT NULL) LIMIT 1)
                    """, method)) { keys.add(MetricKey.RECORDED_REFUNDED); keys.add(MetricKey.NET_RECORDED); }
            }
            if (exists("SELECT EXISTS (SELECT 1 FROM orders WHERE creation_recorded_at_utc_us IS NULL AND payment_method=? LIMIT 1)",method))
                keys.add(MetricKey.ORDER_GROSS);
            if (exists("SELECT EXISTS (SELECT 1 FROM orders WHERE creation_recorded_at_utc_us IS NULL AND payment_method=? AND status='CANCELLED' LIMIT 1)",method))
                keys.add(MetricKey.CANCELLED_VALUE);
            if (!method.equals("EXCHANGE") && exists("""
                    SELECT EXISTS (SELECT 1 FROM orders o WHERE creation_recorded_at_utc_us IS NULL
                    AND payment_method=? AND status<>'CANCELLED' AND payment_status<>'NOT_REQUIRED' LIMIT 1)
                    """,method)) {
                keys.add(MetricKey.OUTSTANDING);
                if (method.equals("COD")) keys.add(MetricKey.COD_AWAITING_COLLECTION);
            }
            if (!keys.isEmpty()) result.add(new Unknown(method,keys));
        }
        return result;
    }

    private boolean exists(String sql, String method) {
        return Boolean.TRUE.equals(jdbc.query(con -> {
            var statement=con.prepareStatement(sql);
            statement.setQueryTimeout(4);
            statement.setString(1, method);
            return statement;
        }, rs -> rs.next() && rs.getBoolean(1)));
    }
    private <T> List<T> query(String sql, Filter f, String method, int limit, RowMapper<T> mapper) {
        return jdbc.query(con -> {
            var s=con.prepareStatement(sql);
            s.setQueryTimeout(6);
            s.setLong(1, f.fromMicros()); s.setLong(2, f.toMicros());
            if (f.method()!=Method.ALL) { s.setString(3,method); s.setInt(4,limit); }
            else s.setInt(3,limit);
            return s;
        }, mapper);
    }
    private static String filter(String field, Method method) { return method==Method.ALL ? "" : " AND " + field + "=? "; }
    private static void append(List<Row> current,List<Row> next) {
        if (next.size()>MAX_ROWS-current.size()) throw new AppException(ErrorCode.VALIDATION_ERROR,"Finance report exceeds row limit; choose shorter dates");
        current.addAll(next);
    }
    private Row collection(ResultSet r,int row) throws SQLException {
        Map<MetricKey,BigDecimal> amounts=new EnumMap<>(MetricKey.class);
        EnumSet<MetricKey> unknown=EnumSet.noneOf(MetricKey.class);
        boolean sourceMatches = "COD".equals(r.getString("method"))
                ? "PAYMENT_COD_V1".equals(r.getString("source"))
                : List.of("PAYMENT_CAPTURE_V1","PAYMENT_CALLBACK_V1","PAYMENT_WEBHOOK_V1").contains(r.getString("source"));
        if (r.getBoolean("valid") && sourceMatches) {
            amounts.put(MetricKey.RECORDED_COLLECTED,r.getBigDecimal("amount"));
            amounts.put(MetricKey.NET_RECORDED,r.getBigDecimal("amount"));
        } else { unknown.add(MetricKey.RECORDED_COLLECTED); unknown.add(MetricKey.NET_RECORDED); }
        return row(Kind.COLLECTION,r,null,amounts,unknown);
    }
    private Row refund(ResultSet r,int row) throws SQLException {
        Map<MetricKey,BigDecimal> amounts=new EnumMap<>(MetricKey.class);
        EnumSet<MetricKey> unknown=EnumSet.noneOf(MetricKey.class);
        if (r.getBoolean("valid") && "REFUND_FINALIZE_V1".equals(r.getString("source"))) {
            amounts.put(MetricKey.RECORDED_REFUNDED,r.getBigDecimal("amount"));
            amounts.put(MetricKey.NET_RECORDED,r.getBigDecimal("amount").negate());
        } else { unknown.add(MetricKey.RECORDED_REFUNDED); unknown.add(MetricKey.NET_RECORDED); }
        return row(Kind.REFUND,r,r.getString("refund_code"),amounts,unknown);
    }
    private Row order(ResultSet r,int row) throws SQLException {
        Map<MetricKey,BigDecimal> amounts=new EnumMap<>(MetricKey.class);
        EnumSet<MetricKey> unknown=EnumSet.noneOf(MetricKey.class);
        BigDecimal gross=r.getBigDecimal("amount");
        String method=r.getString("method"), status=r.getString("status"), payStatus=r.getString("payment_status");
        boolean cash="COD".equals(method)||"ONLINE".equals(method);
        boolean valid=gross!=null&&gross.signum()>=0 && ((cash && "ORDER_CHECKOUT_V1".equals(r.getString("source")))
                || ("EXCHANGE".equals(method)&&"ORDER_EXCHANGE_V1".equals(r.getString("source"))&&gross.signum()==0));
        add(amounts,unknown,MetricKey.ORDER_GROSS,gross,valid);
        if ("CANCELLED".equals(status)) add(amounts,unknown,MetricKey.CANCELLED_VALUE,gross,valid);
        else if (cash && !"NOT_REQUIRED".equals(payStatus)) {
            boolean orderIndicatesPaid=List.of("PAID","PARTIALLY_REFUNDED","REFUNDED").contains(payStatus);
            boolean collected=r.getBoolean("paid_proof");
            boolean observed=r.getBoolean("paid_observed")||orderIndicatesPaid;
            boolean paymentConsistent=r.getString("payment_id")==null ||
                    (gross!=null&&r.getBigDecimal("payment_amount")!=null&&gross.compareTo(r.getBigDecimal("payment_amount"))==0
                    &&method.equals(r.getString("payment_method")));
            boolean reliable=valid&&paymentConsistent&&((observed&&collected&&orderIndicatesPaid)
                    ||(!observed&&List.of("PENDING","FAILED").contains(payStatus)));
            BigDecimal outstanding=collected?BigDecimal.ZERO:gross;
            add(amounts,unknown,MetricKey.OUTSTANDING,outstanding,reliable);
            if ("COD".equals(method)) add(amounts,unknown,MetricKey.COD_AWAITING_COLLECTION,outstanding,reliable);
        }
        return row(Kind.ORDER,r,null,amounts,unknown);
    }
    private static void add(Map<MetricKey,BigDecimal> amounts,EnumSet<MetricKey> unknown,MetricKey key,BigDecimal amount,boolean valid) {
        if (valid && amount!=null) amounts.put(key,amount); else unknown.add(key);
    }
    private static Row row(Kind kind,ResultSet r,String refund,Map<MetricKey,BigDecimal> amount,EnumSet<MetricKey> unknown) throws SQLException {
        return new Row(kind,r.getString("id"),r.getString("order_code"),r.getString("payment_code"),refund,
                r.getString("method"),r.getLong("recorded"),r.getString("source"),r.getString("status"),amount,unknown);
    }
}
