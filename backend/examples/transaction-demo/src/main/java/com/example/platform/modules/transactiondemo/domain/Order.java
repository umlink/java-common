package com.example.platform.modules.transactiondemo.domain;

public record Order(String id, String sku, int quantity, Status status) {
    public enum Status { PLACED, CANCELLED, COMPLETED }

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
