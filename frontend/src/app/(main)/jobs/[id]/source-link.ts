// 원문 링크를 보여 줄지 정하는 곳. 마감되거나 내려간 공고의 링크 규칙은 여기만 고친다.
// 상태와 상관없이 보여 준다(12-24 오너 결정).
import type { PostingDetail } from "../_lib/types";

// 공공데이터포털 API 로 모은 공고의 원문 주소 앞부분과 제공 기관
const PUBLIC_DATA_SOURCES = [
  ["https://job.alio.go.kr/", "재정경제부"],
  ["https://work.sen.go.kr/", "서울특별시교육청"],
];

export function sourceLink({ sourceUrl }: PostingDetail) {
  // 가져온 공고의 주소는 사용자가 넣은 값이라 http(s) 만 링크로 만든다.
  if (!sourceUrl || !/^https?:\/\//i.test(sourceUrl)) {
    return null;
  }
  const source = PUBLIC_DATA_SOURCES.find(([prefix]) => sourceUrl.startsWith(prefix));
  return {
    href: sourceUrl,
    attribution: source ? `출처: 공공데이터포털(${source[1]})` : null,
  };
}
