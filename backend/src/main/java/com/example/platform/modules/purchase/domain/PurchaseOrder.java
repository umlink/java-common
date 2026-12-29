package com.example.platform.modules.purchase.domain;

import java.time.Instant;

public record PurchaseOrder(String orderNo, String supplier, Status status, String remark,
                            Instant createdAt, Instant finishedAt) {

    public enum Status { PENDING, RECEIVED, CANCELLED }
    public enum Transition { APPLY, REPLAY, CONFLICT }

    public Transition transitionTo(Status target) {
        if (status == target) {
            return Transition.REPLAY;
        }
        return status == Status.PENDING ? Transition.APPLY : Transition.CONFLICT;
    }
}
