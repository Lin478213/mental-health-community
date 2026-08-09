package cn.heartisland.assessment.service;

import cn.heartisland.assessment.AssessmentErrorCode;
import cn.heartisland.assessment.AssessmentException;

import java.util.List;
import java.util.Map;

public class ScaleCatalog {
    public static final String CATALOG_VERSION = "2026-07-24";

    private final Map<String, ScaleDefinition> scales;

    public ScaleCatalog() {
        this.scales = Map.of(
                "PHQ9", phq9(),
                "GAD7", gad7(),
                "WHO5", who5());
    }

    public List<ScaleDefinition> all() {
        return List.of(scales.get("PHQ9"), scales.get("GAD7"), scales.get("WHO5"));
    }

    public ScaleDefinition require(String code, String version) {
        String normalized = code == null ? "" : code.trim().toUpperCase();
        ScaleDefinition scale = scales.get(normalized);
        if (scale == null || (version != null && !version.isBlank() && !scale.version().equals(version))) {
            throw new AssessmentException(AssessmentErrorCode.SCALE_NOT_FOUND, "scale/version");
        }
        return scale;
    }

    public ScoringResult score(String code, String version, Map<String, Integer> answers) {
        ScaleDefinition scale = require(code, version);
        if (answers == null || answers.size() != scale.questions().size()) {
            throw new AssessmentException(AssessmentErrorCode.INVALID_REQUEST, "answer count");
        }
        int raw = 0;
        for (QuestionDefinition question : scale.questions()) {
            Integer value = answers.get(question.code());
            if (value == null || scale.options().stream().noneMatch(option -> option.value() == value)) {
                throw new AssessmentException(AssessmentErrorCode.INVALID_REQUEST, "answer " + question.code());
            }
            raw += value;
        }
        if (answers.keySet().stream().anyMatch(key -> scale.questions().stream().noneMatch(q -> q.code().equals(key)))) {
            throw new AssessmentException(AssessmentErrorCode.INVALID_REQUEST, "unknown question");
        }
        return switch (scale.code()) {
            case "PHQ9" -> phq9Score(raw, answers.get("PHQ9_Q9"));
            case "GAD7" -> gad7Score(raw);
            case "WHO5" -> who5Score(raw);
            default -> throw new AssessmentException(AssessmentErrorCode.SCALE_NOT_FOUND, scale.code());
        };
    }

    private static ScoringResult phq9Score(int raw, int selfHarmAnswer) {
        String code;
        String label;
        if (raw <= 4) { code = "MINIMAL"; label = "较少"; }
        else if (raw <= 9) { code = "MILD"; label = "轻度"; }
        else if (raw <= 14) { code = "MODERATE"; label = "中度"; }
        else if (raw <= 19) { code = "MODERATELY_SEVERE"; label = "中重度"; }
        else { code = "SEVERE"; label = "重度"; }
        boolean highRisk = selfHarmAnswer > 0;
        return new ScoringResult(raw, null, code, label, highRisk ? "HIGH" : "NONE",
                highRisk ? "你的回答显示你近期出现过伤害自己的想法。请优先联系可信任的人或专业支持；如果你正处于紧迫危险中，请立即联系当地急救服务。" : null);
    }

    private static ScoringResult gad7Score(int raw) {
        if (raw <= 4) return new ScoringResult(raw, null, "MINIMAL", "较少", "NONE", null);
        if (raw <= 9) return new ScoringResult(raw, null, "MILD", "轻度", "NONE", null);
        if (raw <= 14) return new ScoringResult(raw, null, "MODERATE", "中度", "NONE", null);
        return new ScoringResult(raw, null, "SEVERE", "重度", "NONE", null);
    }

    private static ScoringResult who5Score(int raw) {
        int percentage = raw * 4;
        if (percentage <= 28) return new ScoringResult(raw, percentage, "VERY_LOW", "幸福感较低", "NONE", null);
        if (percentage <= 48) return new ScoringResult(raw, percentage, "LOW", "幸福感偏低", "NONE", null);
        return new ScoringResult(raw, percentage, "GOOD", "幸福感良好", "NONE", null);
    }

    private static ScaleDefinition phq9() {
        return scale("PHQ9", "PHQ-9", "了解最近两周抑郁相关症状的频率", "最近两周", 3,
                "PHQ-9 standard scoring", false,
                List.of(
                        q("PHQ9_Q1", 1, "做事时提不起劲或没有兴趣", false),
                        q("PHQ9_Q2", 2, "感到心情低落、沮丧或绝望", false),
                        q("PHQ9_Q3", 3, "入睡困难、睡不安稳或睡眠过多", false),
                        q("PHQ9_Q4", 4, "感觉疲倦或没有活力", false),
                        q("PHQ9_Q5", 5, "食欲不振或吃得太多", false),
                        q("PHQ9_Q6", 6, "觉得自己很糟，或觉得自己失败、让自己或家人失望", false),
                        q("PHQ9_Q7", 7, "对事物专注有困难，例如阅读或看电视时", false),
                        q("PHQ9_Q8", 8, "动作或说话变得缓慢，或相反地烦躁、坐立不安", false),
                        q("PHQ9_Q9", 9, "有不如死去或用某种方式伤害自己的想法", true)),
                List.of(o(0, "完全没有"), o(1, "有几天"), o(2, "一半以上时间"), o(3, "几乎每天")));
    }

    private static ScaleDefinition gad7() {
        return scale("GAD7", "GAD-7", "了解最近两周焦虑相关症状的频率", "最近两周", 3,
                "GAD-7 standard scoring", false,
                List.of(
                        q("GAD7_Q1", 1, "感到紧张、焦虑或急切", false),
                        q("GAD7_Q2", 2, "不能停止或控制担忧", false),
                        q("GAD7_Q3", 3, "对各种各样的事情担忧过多", false),
                        q("GAD7_Q4", 4, "很难放松下来", false),
                        q("GAD7_Q5", 5, "由于不安而无法静坐", false),
                        q("GAD7_Q6", 6, "变得容易烦恼或急躁", false),
                        q("GAD7_Q7", 7, "感到似乎将有可怕的事情发生而害怕", false)),
                List.of(o(0, "完全没有"), o(1, "有几天"), o(2, "一半以上时间"), o(3, "几乎每天")));
    }

    private static ScaleDefinition who5() {
        return scale("WHO5", "WHO-5", "回顾最近两周的主观幸福感", "最近两周", 2,
                "WHO-5 standard scoring", true,
                List.of(
                        q("WHO5_Q1", 1, "我感到心情愉快、精神良好", false),
                        q("WHO5_Q2", 2, "我感到平静和放松", false),
                        q("WHO5_Q3", 3, "我感到充满活力", false),
                        q("WHO5_Q4", 4, "我醒来时感到清新并得到充分休息", false),
                        q("WHO5_Q5", 5, "我的日常生活中充满令我感兴趣的事物", false)),
                List.of(o(5, "所有时间"), o(4, "大部分时间"), o(3, "超过一半时间"),
                        o(2, "少于一半时间"), o(1, "偶尔"), o(0, "完全没有")));
    }

    private static ScaleDefinition scale(String code, String name, String description, String recallPeriod,
                                         int minutes, String source, boolean higherIsBetter,
                                         List<QuestionDefinition> questions, List<OptionDefinition> options) {
        return new ScaleDefinition(code, "1.0-zh-CN", "1.0", name, description, recallPeriod, minutes,
                source, higherIsBetter, questions, options);
    }

    private static QuestionDefinition q(String code, int position, String text, boolean riskSensitive) {
        return new QuestionDefinition(code, position, text, riskSensitive);
    }

    private static OptionDefinition o(int value, String label) {
        return new OptionDefinition(value, label);
    }

    public record ScaleDefinition(String code, String version, String scoringVersion, String name,
                                  String description, String recallPeriod, int estimatedMinutes, String source,
                                  boolean higherIsBetter, List<QuestionDefinition> questions,
                                  List<OptionDefinition> options) { }
    public record QuestionDefinition(String code, int position, String text, boolean riskSensitive) { }
    public record OptionDefinition(int value, String label) { }
    public record ScoringResult(int rawScore, Integer standardizedScore, String severityCode,
                                String severityLabel, String riskLevel, String riskMessage) { }
}
