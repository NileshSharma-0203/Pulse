package dev.pulse.worker;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CheckOutcomeTest {
    @Test
    void sanitizesSecretsAndNewlines() {
        String s = CheckOutcome.sanitize("failed at https://x.io/?token=abc123&b=1\nnext line");
        assertThat(s).doesNotContain("abc123").doesNotContain("\n").contains("token=[redacted]");
    }

    @Test
    void truncatesLongMessages() {
        assertThat(CheckOutcome.sanitize("x".repeat(1000))).hasSizeLessThanOrEqualTo(301);
    }
}
