package com.teamlifebind.common;

import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;

/** A lobby selection is consumed only when an RG expedition actually starts. */
public final class RogueReplay {
    private Long nextSeed;

    public boolean select(String code) {
        if ("random".equalsIgnoreCase(code)) {
            nextSeed = null;
            return true;
        }
        if (code == null || !code.matches("[0-9a-fA-F]{1,16}")) return false;
        nextSeed = Long.parseUnsignedLong(code, 16);
        return true;
    }

    public String code() {
        return nextSeed == null ? "" : Long.toUnsignedString(nextSeed, 16);
    }

    public long take(LongSupplier random) {
        if (nextSeed == null) return random.getAsLong();
        long selected = nextSeed;
        nextSeed = null;
        return selected;
    }

    public String dialog(String title, String label, UnaryOperator<String> quote) {
        return """
            {"type":"minecraft:confirmation","title":%s,"inputs":[{"type":"minecraft:text","key":"code","label":%s,"initial":"%s","max_length":16}],\
            "yes":{"label":{"translate":"gui.done"},"action":{"type":"minecraft:dynamic/run_command","template":"/tlb rg replay $(code)"}},\
            "no":{"label":{"translate":"gui.cancel"}}}""".formatted(quote.apply(title), quote.apply(label), code());
    }
}
