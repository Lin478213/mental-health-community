package cn.heartisland.assessment.service;

import java.util.List;

public interface InterpretationClient {
    InterpretationOutcome interpret(InterpretationRequest request);

    record InterpretationRequest(String scaleCode, String scaleVersion, int rawScore,
                                 Integer standardizedScore, String severityCode,
                                 String severityLabel, String riskLevel, String language) { }

    record InterpretationContent(String summary, String disclaimer, List<String> suggestions,
                                 List<String> seekProfessionalHelpWhen) { }

    record InterpretationOutcome(String status, InterpretationContent content, String provider,
                                 String model, String promptVersion, long latencyMs,
                                 Integer promptTokens, Integer completionTokens, String errorCode) {
        public static InterpretationOutcome fallback(InterpretationRequest request, String model,
                                                     String promptVersion, long latencyMs, String errorCode) {
            String summary = "本次量表得分处于“" + request.severityLabel() + "”范围。这个结果反映你近期的自我感受，不等于医学诊断。";
            InterpretationContent content = new InterpretationContent(
                    summary,
                    "量表和自动解读仅用于自我了解，不能替代医生或心理专业人员的诊断与治疗。",
                    List.of("留意近期的睡眠、精力和情绪变化", "给自己安排一个可完成的小目标", "如果困扰持续或影响生活，可以联系专业人员"),
                    "HIGH".equals(request.riskLevel())
                            ? List.of("如果你正有伤害自己的打算或无法保证自身安全，请立即联系当地急救服务并让可信任的人陪伴你")
                            : List.of("症状持续两周以上或明显影响学习、工作、睡眠和关系时"));
            return new InterpretationOutcome("FALLBACK", content, "deepseek", model, promptVersion,
                    latencyMs, null, null, errorCode);
        }
    }
}
