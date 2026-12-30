// 원문 링크를 보여 줄지 정하는 곳. 마감되거나 내려간 공고의 링크 규칙은 여기만 고친다.
// 상태와 상관없이 보여 준다(12-24 오너 결정).
import type { PostingDetail } from "../_lib/types";

// 공공데이터포털 API 수집기가 만드는 원문 주소 모양과 제공 기관
const PUBLIC_DATA_SOURCES: [RegExp, string][] = [
  [/^https:\/\/job\.alio\.go\.kr\/recruitview\.do\?idx=\d+$/, "재정경제부"],
  [
    /^https:\/\/work\.sen\.go\.kr\/work\/search\/recInfo\/BD_selectRecDetail\.do\?q_rcrtSn=\d+$/,
    "서울특별시교육청",
  ],
];

export function sourceLink({ sourceUrl, sourceType }: PostingDetail) {
  // 가져온 공고의 주소는 사용자가 넣은 값이라 http(s) 만 링크로 만든다.
  if (!sourceUrl || !/^https?:\/\//i.test(sourceUrl)) {
    return null;
  }
  // 회원이 가져온 공고는 같은 주소여도 우리가 API 로 받은 것이 아니다.
  const source =
    sourceType === "CRAWLED"
      ? PUBLIC_DATA_SOURCES.find(([pattern]) => pattern.test(sourceUrl))
      : undefined;
  return {
    href: sourceUrl,
    attribution: source ? `출처: 공공데이터포털(${source[1]})` : null,
  };
}
