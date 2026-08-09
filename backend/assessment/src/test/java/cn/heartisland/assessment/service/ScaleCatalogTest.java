package cn.heartisland.assessment.service;

import cn.heartisland.assessment.AssessmentException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScaleCatalogTest {
    private final ScaleCatalog catalog = new ScaleCatalog();

    @Test
    void scoresAllScaleBoundariesDeterministically() {
        assertThat(catalog.score("PHQ9", "1.0-zh-CN", answers("PHQ9", 9, 0)).severityCode()).isEqualTo("MINIMAL");
        assertThat(catalog.score("PHQ9", "1.0-zh-CN", answers("PHQ9", 9, 3)).rawScore()).isEqualTo(27);
        assertThat(catalog.score("GAD7", "1.0-zh-CN", answers("GAD7", 7, 2)).severityCode()).isEqualTo("MODERATE");
        assertThat(catalog.score("WHO5", "1.0-zh-CN", answers("WHO5", 5, 5)).standardizedScore()).isEqualTo(100);
        assertThat(catalog.score("WHO5", "1.0-zh-CN", answers("WHO5", 5, 0)).severityCode()).isEqualTo("VERY_LOW");
    }

    @Test
    void phq9SelfHarmAnswerAlwaysTriggersLocalRiskRule() {
        Map<String, Integer> answers = answers("PHQ9", 9, 0);
        answers.put("PHQ9_Q9", 1);
        var result = catalog.score("PHQ9", "1.0-zh-CN", answers);
        assertThat(result.rawScore()).isEqualTo(1);
        assertThat(result.riskLevel()).isEqualTo("HIGH");
        assertThat(result.riskMessage()).contains("优先联系");
    }

    @Test
    void rejectsMissingUnknownAndOutOfRangeAnswers() {
        Map<String, Integer> missing = answers("GAD7", 7, 0);
        missing.remove("GAD7_Q7");
        assertThatThrownBy(() -> catalog.score("GAD7", "1.0-zh-CN", missing)).isInstanceOf(AssessmentException.class);

        Map<String, Integer> invalid = answers("WHO5", 5, 0);
        invalid.put("WHO5_Q2", 6);
        assertThatThrownBy(() -> catalog.score("WHO5", "1.0-zh-CN", invalid)).isInstanceOf(AssessmentException.class);
    }

    private static Map<String, Integer> answers(String prefix, int count, int value) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (int i = 1; i <= count; i++) result.put(prefix + "_Q" + i, value);
        return result;
    }
}
