package com.example.platform.modules.transactiondemo.domain;

public record Order(String id, String sku, int quantity, Status status) {
    public enum Status {
        PLACED("PLACED"),
        CANCELLED("CANCELLED"),
        COMPLETED("COMPLETED");

        private final String code;

        Status(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }

        public static Status fromCode(String code) {
            for (Status status : values()) {
                if (status.code.equals(code)) {
                    return status;
                }
            }
            throw new IllegalArgumentException("Unknown order status");
        }
    }

    public boolean matches(OrderIntent intent) {
        return sku.equals(intent.sku()) && quantity == intent.quantity();
    }

    public boolean needsTransitionTo(Status target) {
        if (status == target) {
            return false;
        }
        if (status != Status.PLACED) {
            throw new InvalidTransition();
        }
        return true;
    }

    public static final class InvalidTransition extends RuntimeException {}
}
