package com.back.domain.posting.entity;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** 회사 이름의 표기 차이를 맞춘다. (주), ㈜, 주식회사, 빈칸, 전각·반각만 다르면 같은 회사로 본다. */
public final class CompanyNames {

    private static final Pattern LEGAL_FORM = Pattern.compile("[(（]주[)）]|㈜|주식회사");

    private CompanyNames() {}

    /** 법인 표시를 뺀 이름. */
    public static String withoutLegalForm(String name) {
        return LEGAL_FORM.matcher(name).replaceAll("").strip();
    }

    public static boolean same(String first, String second) {
        String key = key(first);
        return !key.isEmpty() && key.equals(key(second));
    }

    private static String key(String name) {
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFKC);
        return withoutLegalForm(normalized).replaceAll("(?U)\\s", "").toLowerCase(Locale.ROOT);
    }
}
