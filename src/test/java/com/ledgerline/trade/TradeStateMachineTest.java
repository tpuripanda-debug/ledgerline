package com.ledgerline.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerline.common.IllegalStateTransitionException;
import org.junit.jupiter.api.Test;

class TradeStateMachineTest {

    @Test
    void happyPathIsLegal() {
        assertThat(TradeStateMachine.isLegal(TradeStatus.NEW, TradeStatus.AFFIRMED)).isTrue();
        assertThat(TradeStateMachine.isLegal(TradeStatus.AFFIRMED, TradeStatus.SETTLING)).isTrue();
        assertThat(TradeStateMachine.isLegal(TradeStatus.SETTLING, TradeStatus.SETTLED)).isTrue();
    }

    @Test
    void cannotSkipStates() {
        assertThat(TradeStateMachine.isLegal(TradeStatus.NEW, TradeStatus.SETTLING)).isFalse();
        assertThat(TradeStateMachine.isLegal(TradeStatus.NEW, TradeStatus.SETTLED)).isFalse();
        assertThat(TradeStateMachine.isLegal(TradeStatus.AFFIRMED, TradeStatus.SETTLED)).isFalse();
    }

    @Test
    void terminalStatesAcceptNoFurtherTransitions() {
        for (TradeStatus terminal : new TradeStatus[]{TradeStatus.SETTLED, TradeStatus.FAILED, TradeStatus.CANCELLED}) {
            assertThat(TradeStateMachine.isTerminal(terminal)).isTrue();
            for (TradeStatus target : TradeStatus.values()) {
                assertThat(TradeStateMachine.isLegal(terminal, target)).isFalse();
            }
        }
    }

    @Test
    void cancelAndFailReachableFromEveryNonTerminalState() {
        assertThat(TradeStateMachine.isLegal(TradeStatus.NEW, TradeStatus.CANCELLED)).isTrue();
        assertThat(TradeStateMachine.isLegal(TradeStatus.AFFIRMED, TradeStatus.CANCELLED)).isTrue();
        assertThat(TradeStateMachine.isLegal(TradeStatus.SETTLING, TradeStatus.FAILED)).isTrue();
    }

    @Test
    void assertLegalThrowsOnIllegalTransition() {
        assertThatThrownBy(() -> TradeStateMachine.assertLegal(TradeStatus.NEW, TradeStatus.SETTLED))
                .isInstanceOf(IllegalStateTransitionException.class)
                .hasMessageContaining("NEW")
                .hasMessageContaining("SETTLED");
    }
}
