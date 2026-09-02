package com.ledgerline.trade;

import com.ledgerline.common.IllegalStateTransitionException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The trade lifecycle: NEW -> AFFIRMED -> SETTLING -> SETTLED, with FAILED
 * and CANCELLED reachable as an abort from any non-terminal state. This is
 * the single source of truth for "is this transition legal" — services
 * must call {@link #assertLegal} before mutating a trade's status.
 */
public final class TradeStateMachine {

    private static final Map<TradeStatus, Set<TradeStatus>> ALLOWED = new EnumMap<>(TradeStatus.class);

    static {
        ALLOWED.put(TradeStatus.NEW, EnumSet.of(TradeStatus.AFFIRMED, TradeStatus.CANCELLED, TradeStatus.FAILED));
        ALLOWED.put(TradeStatus.AFFIRMED, EnumSet.of(TradeStatus.SETTLING, TradeStatus.CANCELLED, TradeStatus.FAILED));
        ALLOWED.put(TradeStatus.SETTLING, EnumSet.of(TradeStatus.SETTLED, TradeStatus.FAILED));
        ALLOWED.put(TradeStatus.SETTLED, EnumSet.noneOf(TradeStatus.class));
        ALLOWED.put(TradeStatus.FAILED, EnumSet.noneOf(TradeStatus.class));
        ALLOWED.put(TradeStatus.CANCELLED, EnumSet.noneOf(TradeStatus.class));
    }

    private TradeStateMachine() {
    }

    public static boolean isLegal(TradeStatus from, TradeStatus to) {
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    public static void assertLegal(TradeStatus from, TradeStatus to) {
        if (!isLegal(from, to)) {
            throw new IllegalStateTransitionException(
                    "Illegal trade transition: " + from + " -> " + to);
        }
    }

    public static boolean isTerminal(TradeStatus status) {
        return ALLOWED.getOrDefault(status, Set.of()).isEmpty();
    }
}
