// 공고 화면에서 값을 사람이 읽는 말로 바꾼다. 서버에 이름 API 가 없는 값은 여기에 둔다.
import type { JobCategory } from "./types";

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
