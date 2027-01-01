package dev.aman.eventrelay.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.aman.eventrelay.config.RelayProperties;
import org.junit.jupiter.api.Test;

class RetryPolicyTest {

    @Test
    void delaysGrowExponentiallyAndCapAtMaximum() {
        RetryPolicy policy = new RetryPolicy(6, 1000, 5000);

        assertThat(policy.delayMs(1)).isEqualTo(1000);
        assertThat(policy.delayMs(2)).isEqualTo(2000);
        assertThat(policy.delayMs(3)).isEqualTo(4000);
        assertThat(policy.delayMs(4)).isEqualTo(5000);
        assertThat(policy.delayMs(5)).isEqualTo(5000);
    }

    @Test
    void exhaustedAfterMaxAttempts() {
        RetryPolicy policy = new RetryPolicy(3, 100, 1000);

        assertThat(policy.exhausted(1)).isFalse();
        assertThat(policy.exhausted(2)).isFalse();
        assertThat(policy.exhausted(3)).isTrue();
        assertThat(policy.exhausted(4)).isTrue();
    }

    @Test
    void rejectsInvalidConfiguration() {
        assertThatThrownBy(() -> new RetryPolicy(0, 100, 1000))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryPolicy(3, 0, 1000))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryPolicy(3, 1000, 100))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryPolicy(3, 100, 1000).delayMs(0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void buildsFromRelayProperties() {
        RelayProperties.Outbox outbox = new RelayProperties.Outbox();
        outbox.setMaxAttempts(4);
        outbox.setBaseBackoffMs(250);
        outbox.setMaxBackoffMs(2000);

        RetryPolicy policy = RetryPolicy.from(outbox);

        assertThat(policy.getMaxAttempts()).isEqualTo(4);
        assertThat(policy.delayMs(1)).isEqualTo(250);
        assertThat(policy.delayMs(2)).isEqualTo(500);
        assertThat(policy.delayMs(3)).isEqualTo(1000);
        assertThat(policy.delayMs(4)).isEqualTo(2000);
    }
}
