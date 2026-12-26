package com.example.platform.modules.transactiondemo.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.example.platform.modules.transactiondemo.domain.Order.Status;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderTest {
    @Test
    void publishedStatusCodesRoundTripAndUnknownCodesAreRejected() {
        assertEquals("PLACED", Status.PLACED.code());
        assertEquals("CANCELLED", Status.CANCELLED.code());
        assertEquals("COMPLETED", Status.COMPLETED.code());
        for (Status status : Status.values()) {
            assertEquals(status, Status.fromCode(status.code()));
        }
        for (String code : new String[]{null, "", "placed", "PENDING", "1"}) {
            assertThrows(IllegalArgumentException.class, () -> Status.fromCode(code));
        }
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"CANCELLED", "COMPLETED"})
    void canFinishOnceAndOnlyReplayTheSameOutcome(Status target) {
        assertTrue(new Order("id", "BOOK", 2, Status.PLACED).needsTransitionTo(target));
        var finished = new Order("id", "BOOK", 2, target);
        assertFalse(finished.needsTransitionTo(target));
        for (var other : Status.values()) {
            if (other != target) {
                assertThrows(Order.InvalidTransition.class, () -> finished.needsTransitionTo(other));
            }
        }
    }

    @Test
    void replayOfClaimedKeyRequiresSameSkuAndQuantityEvenAfterCancellation() {
        var order = new Order("id", "BOOK", 2, Status.CANCELLED);
        assertTrue(order.matches(new OrderIntent("key", "BOOK", 2)));
        assertFalse(order.matches(new OrderIntent("key", "book", 2)));
        assertFalse(order.matches(new OrderIntent("key", "BOOK", 1)));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0})
    void quantityMustBePositive(int quantity) {
        assertThrows(OrderIntent.Invalid.class, () -> new OrderIntent("key", "BOOK", quantity));
    }

    @Test
    void exactKeyAndSkuBoundaries() {
        String key = "k".repeat(96) + "._:-";
        String sku = "A".repeat(30) + "_-";
        assertEquals(key, new OrderIntent(key, sku, 1).key());
        for (String value : new String[]{null, "", "a/b", key + "x"}) {
            assertThrows(OrderIntent.Invalid.class, () -> new OrderIntent(value, sku, 1));
        }
        for (String value : new String[]{null, "", "a.b", sku + "x"}) {
            assertThrows(OrderIntent.Invalid.class, () -> new OrderIntent(key, value, 1));
        }
    }
}
