package com.iceeboot.framework.service.agent.memory;

import java.util.regex.Pattern;

/** 仅处理整句操作指令。模型工具参数、引文与历史消息不能触发这些操作。 */
record MemoryCommand(String target, String value, boolean entity) {
    private static final Pattern FORGET = Pattern.compile(
            "(?:/forget\\s+|(?:请)?忘记(?:我的)?\\s*)([\\p{L}][\\p{L}0-9_]{0,47})[。!]?");
    private static final Pattern CORRECT = Pattern.compile(
            "(?:/correct\\s+([a-z][a-z0-9_]*)\\s+|(?:请)?把(?:我的)?([\\p{L}][\\p{L}0-9_]{0,47}?)(?:改为|改成))([^？?！!。\\r\\n]{1,240})[。]?");

    private static final Pattern FORGET_ENTITY = Pattern.compile(
            "(?:/forget-entity\\s+|(?:请)?忘记实体\\s*)([\\p{L}\\p{N}_ -]{1,64})[。]?");

    private static final Pattern OPT_OUT = Pattern.compile(
            "(?:不要|别|不必)(?:记住|记录|保存|存储)|(?:do not|don['’]t) +(?:remember|record|save|store)\\b",
            Pattern.CASE_INSENSITIVE);

    static boolean optsOut(String text) {
        return OPT_OUT.matcher(text).find();
    }

    static MemoryCommand parse(String question) {
        String text = question.strip();
        if (text.endsWith("吗") || text.endsWith("么")) return null;
        var entity = FORGET_ENTITY.matcher(text);
        if (entity.matches()) return new MemoryCommand(entity.group(1).strip(), null, true);
        var forget = FORGET.matcher(text);
        if (forget.matches()) return new MemoryCommand(forget.group(1), null, false);
        var correct = CORRECT.matcher(text);
        if (!correct.matches()) return null;
        String field = correct.group(1) == null ? correct.group(2) : correct.group(1);
        return new MemoryCommand(field, correct.group(3).strip(), false);
    }
}
