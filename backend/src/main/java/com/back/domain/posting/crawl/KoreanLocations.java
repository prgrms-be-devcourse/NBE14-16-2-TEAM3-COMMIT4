package com.back.domain.posting.crawl;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 채용 시스템의 근무지 글자에서 한국인지, 우리 표의 어느 지역인지 읽는다. 글자 모양은 회사마다 다르다. */
final class KoreanLocations {

    private static final Pattern COUNTRY = pattern("\\bkorea\\b|한국|대한민국");
    // 'Korea' 가 들어 있어 먼저 지운다
    private static final Pattern NORTH = pattern("north\\s+korea");

    // 지역 표의 이름과 근무지에 적히는 지명. 광역시·도와, 처음 넣은 회사들의 공고에 나오는 지명만 적는다.
    private static final Map<String, Pattern> REGIONS = Map.ofEntries(
            region("서울", "\\bseoul\\b|서울"),
            region("경기", "\\b(gyeonggi|pangyo|seongnam|suwon|hwaseong|dongtan)\\b|경기|판교|성남|수원|화성|동탄"),
            region("부산", "\\bbusan\\b|부산"),
            region("대구", "\\bdaegu\\b|대구"),
            region("인천", "\\b(incheon|songdo)\\b|인천|송도"),
            region("전남광주", "\\b(gwangju|jeollanam|south jeolla)\\b|광주|전남|전라남"),
            region("대전", "\\bdaejeon\\b|대전"),
            region("울산", "\\bulsan\\b|울산"),
            region("세종", "\\bsejong\\b|세종"),
            region("강원", "\\bgangwon\\b|강원"),
            region("충북", "\\b(chungcheongbuk|north chungcheong)\\b|충북|충청북"),
            region("충남", "\\b(chungcheongnam|south chungcheong)\\b|충남|충청남"),
            region("전북", "\\b(jeollabuk|north jeolla|jeonbuk)\\b|전북|전라북"),
            region("경북", "\\b(gyeongsangbuk|north gyeongsang)\\b|경북|경상북"),
            region("경남", "\\b(gyeongsangnam|south gyeongsang|changwon)\\b|경남|경상남|창원"),
            region("제주", "\\bjeju\\b|제주"));

    private KoreanLocations() {}

    static boolean isKorean(List<String> locations) {
        return locations.stream()
                .map(location -> NORTH.matcher(location).replaceAll(""))
                .anyMatch(location -> COUNTRY.matcher(location).find()
                        || REGIONS.values().stream()
                                .anyMatch(region -> region.matcher(location).find()));
    }

    /** 지역 하나로 모일 때만. 없거나 둘 이상이면 null. */
    static String region(List<String> locations) {
        List<String> found = REGIONS.entrySet().stream()
                .filter(region -> locations.stream()
                        .anyMatch(
                                location -> region.getValue().matcher(location).find()))
                .map(Map.Entry::getKey)
                .toList();
        return found.size() == 1 ? found.getFirst() : null;
    }

    private static Map.Entry<String, Pattern> region(String name, String regex) {
        return Map.entry(name, pattern(regex));
    }

    private static Pattern pattern(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }
}
