// 공고 화면에서 값을 사람이 읽는 말로 바꾼다. 서버에 이름 API 가 없는 값은 여기에 둔다.
import type {
  ApplicationStatus,
  CompanySize,
  JobCategory,
  PostingStatus,
  PostingSummary,
  SourceType,
} from "./types";

export const JOB_CATEGORY_NAMES: Record<JobCategory, string> = {
  BACKEND: "백엔드",
  FRONTEND: "프론트엔드",
  FULLSTACK: "풀스택",
  MOBILE: "모바일",
  DATA: "데이터",
  INFRA: "인프라",
  DEV_OTHER: "기타 개발(보안·QA·임베디드·게임)",
  PLANNING: "기획·PM",
  MARKETING: "마케팅·홍보",
  DESIGN: "디자인",
  CONTENT: "콘텐츠·미디어·예술",
  HR_ADMIN: "인사·총무·사무",
  ACCOUNTING: "회계·재무·세무",
  LEGAL: "법무",
  FINANCE: "금융·보험",
  SALES: "영업·판매",
  CUSTOMER_SUPPORT: "고객 상담",
  LOGISTICS: "무역·물류·운송",
  PRODUCTION: "생산·품질·정비",
  ENGINEERING: "연구·공학(기계·전기·화학·바이오)",
  CONSTRUCTION: "건설·건축",
  HEALTHCARE: "의료·보건",
  EDUCATION: "교육",
  PUBLIC_WELFARE: "복지·공공·안전",
  PERSONAL_SERVICE: "서비스(음식·숙박·여행·미용·경비·청소·스포츠)",
  OTHER: "기타",
};

export const CAREER_RANGE_NAMES = {
  NEW: "신입",
  Y1_3: "1~3년",
  Y4_6: "4~6년",
  Y7_PLUS: "7년 이상",
};

const COMPANY_SIZE_NAMES: Record<CompanySize, string> = {
  STARTUP: "스타트업",
  SMALL: "중소기업",
  MID: "중견기업",
  LARGE: "대기업",
  FOREIGN: "외국계",
};

export const SOURCE_NAMES: Record<SourceType, string> = {
  CRAWLED: "수집",
  USER: "사용자",
  COMPANY: "기업",
};

const DAY_MS = 24 * 60 * 60 * 1000;
const KST_OFFSET_MS = 9 * 60 * 60 * 1000;

/** 한국 날짜로 `YYYY-MM-DD` */
export function kstDate(now: Date): string {
  return new Date(now.getTime() + KST_OFFSET_MS).toISOString().slice(0, 10);
}

export type Dday = { label: string; state: "urgent" | "closed" | null };

/** 마감까지 남은 날. 날짜는 한국 시간으로 센다. */
export function dday(deadline: string | null, status: PostingStatus | null, now: Date): Dday {
  const today = kstDate(now);
  const days = deadline === null ? null : (Date.parse(deadline) - Date.parse(today)) / DAY_MS;

  if (status === "CLOSED" || (days !== null && days < 0)) {
    return { label: "마감", state: "closed" };
  }
  if (days === null) {
    return { label: "상시", state: null };
  }
  return { label: days === 0 ? "D-DAY" : `D-${days}`, state: days <= 3 ? "urgent" : null };
}

/** 카드의 설명줄. 비어 있는 칸은 뺀다. */
export function metaLine(
  posting: Pick<PostingSummary, "jobCategory" | "experience" | "company" | "region" | "sourceType">,
): string {
  const { jobCategory, experience, company, region, sourceType } = posting;
  return [
    jobCategory && JOB_CATEGORY_NAMES[jobCategory],
    experience?.trim(),
    company.companySize && COMPANY_SIZE_NAMES[company.companySize],
    region?.name,
    sourceType && SOURCE_NAMES[sourceType],
  ]
    .filter(Boolean)
    .join(" · ");
}

// 지원 상태의 이름과 색(DESIGN.md)
export const APPLICATION_STATUSES: Record<ApplicationStatus, { name: string; tone: string }> = {
  PREPARING: { name: "준비 중", tone: "tone-neutral" },
  APPLIED: { name: "지원 완료", tone: "tone-accent" },
  DOC_PASSED: { name: "서류 합격", tone: "tone-info" },
  INTERVIEW: { name: "면접", tone: "tone-notice" },
  FINAL_PASSED: { name: "최종 합격", tone: "tone-success" },
  REJECTED: { name: "불합격", tone: "tone-danger" },
};

/** `2027-01-07` 을 "1월 7일 (목)" 으로 */
export function deadlineDate(deadline: string): string {
  const date = new Date(deadline);
  const weekday = "일월화수목금토"[date.getUTCDay()];
  return `${date.getUTCMonth() + 1}월 ${date.getUTCDate()}일 (${weekday})`;
}
