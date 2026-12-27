package com.locnguyen.ecommerce.domains.inventory.count;

import java.util.List;
import java.util.UUID;

public final class CountImport {

    private CountImport() {
    }

    public enum Status { QUEUED, READY, INVALID, COMMITTED, CONFLICT, FAILED }

    public record Error(String column, String code) {
    }

    public record Key(String warehouseCode, String sku) {
    }

    public record Input(int row, String warehouseCode, String sku, UUID inventoryId, UUID variantId,
                        UUID warehouseId, Long stockVersion, Integer countedOnHand, String reason,
                        List<Error> errors) {
        public Key key() {
            return new Key(warehouseCode, sku);
        }
    }

    public record Balance(int onHand, int reserved, int available) {
        public Balance(int onHand, int reserved) {
            this(onHand, reserved, onHand - reserved);
        }
    }

    public record Line(Input source, Balance before, Balance after, Integer delta, List<Error> errors) {

        public Line withError(String column, String code) {
            return new Line(source, before, after, delta, List.of(new Error(column, code)));
        }
    }

    public record Summary(int rows, int increases, int decreases, int unchanged, int errors,
                          long beforeOnHand, long afterOnHand, long reserved,
                          long beforeAvailable, long afterAvailable) {

        public static Summary from(List<Line> rows) {
            int increases = 0;
            int decreases = 0;
            int unchanged = 0;
            int errors = 0;
            long before = 0;
            long after = 0;
            long reserved = 0;
            for (Line line : rows) {
                if (!line.errors().isEmpty()) {
                    errors++;
                    continue;
                }
                int delta = line.delta();
                if (delta > 0) {
                    increases++;
                } else if (delta < 0) {
                    decreases++;
                } else {
                    unchanged++;
                }
                before += line.before().onHand();
                after += line.after().onHand();
                reserved += line.before().reserved();
            }
            return new Summary(rows.size(), increases, decreases, unchanged, errors,
                    before, after, reserved, before - reserved, after - reserved);
        }
    }

    public record Preview(List<Line> rows, Summary summary) {
        public Preview(List<Line> rows) {
            this(rows, Summary.from(rows));
        }
    }

    public record Report(UUID id, Status status, Preview preview) {
    }

    public record Job(UUID batchId, UUID previewToken, Status status, Summary summary, String failureCode) {
    }
}
