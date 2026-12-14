package vn.worth;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

final class Settlement {
    private final AtomicBoolean closed = new AtomicBoolean();

    boolean claim() { return closed.compareAndSet(false,true); }

    // A thrown provider exception is ambiguous: it may have credited the account already.
    static boolean pay(BooleanSupplier deposit, Runnable refund) {
        if (deposit.getAsBoolean()) return true;
        refund.run();
        return false;
    }
}
