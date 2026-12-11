package com.talentforge.api.summary;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EvidenceTextTest {

    @Test
    void blankBecomesNull() {
        assertThat(EvidenceText.clean(null, 50)).isNull();
        assertThat(EvidenceText.clean(" \n\t\u200b ", 50)).isNull();
    }

    @Test
    void controlCharactersAndWhitespaceCollapse() {
        assertThat(EvidenceText.clean("Clear\n\nanswers\u0000 and\u200b\ttrade-offs.", 100))
                .isEqualTo("Clear answers and trade-offs.");
    }

    @Test
    void contactDetailsAreMasked() {
        assertThat(EvidenceText.clean("Mail ana.ruiz+jobs@example.org or call +34 612 345 678, see "
                + "https://example.org/x?y=1 and www.example.org/cv", 200))
                .isEqualTo("Mail [email] or call [phone], see [link] and [link]");
    }

    @Test
    void shortNumbersStay() {
        assertThat(EvidenceText.clean("Solved 3 of 4 tasks in 45 minutes, 2026 plan.", 100))
                .isEqualTo("Solved 3 of 4 tasks in 45 minutes, 2026 plan.");
    }

    @Test
    void longTextIsClippedByCodePoints() {
        String clipped = EvidenceText.clean("😀".repeat(30), 10);
        assertThat(clipped.codePointCount(0, clipped.length())).isEqualTo(10);
        assertThat(clipped).endsWith("…").startsWith("😀😀😀😀😀😀😀😀😀");
    }
}
