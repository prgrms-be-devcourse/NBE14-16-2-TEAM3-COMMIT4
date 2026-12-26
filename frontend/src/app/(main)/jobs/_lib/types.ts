// 공고 목록·상세 API(`GET /postings`, `GET /postings/{id}`)의 응답 타입.
import type { CursorPageResponse } from "@/lib/api/types";

export type JobCategory =
  | "BACKEND"
  | "FRONTEND"
  | "FULLSTACK"
  | "MOBILE"
  | "DATA"
  | "INFRA"
  | "DEV_OTHER"
  | "PLANNING"
  | "MARKETING"
  | "DESIGN"
  | "CONTENT"
  | "HR_ADMIN"
  | "ACCOUNTING"
  | "LEGAL"
  | "FINANCE"
  | "SALES"
  | "CUSTOMER_SUPPORT"
  | "LOGISTICS"
  | "PRODUCTION"
  | "ENGINEERING"
  | "CONSTRUCTION"
  | "HEALTHCARE"
  | "EDUCATION"
  | "PUBLIC_WELFARE"
  | "PERSONAL_SERVICE"
  | "OTHER";

export type CompanySize = "STARTUP" | "SMALL" | "MID" | "LARGE" | "FOREIGN";
export type PostingStatus = "OPEN" | "CLOSED";
export type SourceType = "CRAWLED" | "USER" | "COMPANY";

export type ApplicationStatus =
  "PREPARING" | "APPLIED" | "DOC_PASSED" | "INTERVIEW" | "FINAL_PASSED" | "REJECTED";

export type Reference = { id: number; name: string };

// 회사 요청으로 내린 공고(담은 공고와 상세에만 온다)는 이름, 제목, 마감일 말고는 비어서 온다.
export type PostingSummary = {
  id: number;
  company: {
    id: number | null;
    name: string;
    logoUrl: string | null;
    companySize: CompanySize | null;
  };
  title: string;
  jobCategory: JobCategory | null;
  experience: string | null;
  minCareerYears: number | null;
  maxCareerYears: number | null;
  region: Reference | null;
  skills: Reference[];
  /** `YYYY-MM-DD`. 상시 채용은 null */
  deadline: string | null;
  status: PostingStatus | null;
  sourceType: SourceType | null;
  isNew: boolean;
  sourceRemoved: boolean;
  myApplication: { id: number; status: ApplicationStatus } | null;
  /** 로그인 전, 커리어 정보를 다 채우지 않았거나 점수가 없으면 null */
  recommendation: { isRecommended: boolean; fitLevel: "HIGH" | "MEDIUM" | "LOW" } | null;
};

export type PostingList = CursorPageResponse<PostingSummary> & { totalCount: number };

export type Requirement = {
  id: number;
  content: string;
  criteria: {
    skills: Reference[];
    matchMode: "ANY" | "ALL";
    minCareerYears: number | null;
    minEducation: "HIGH" | "ASSOCIATE" | "BACHELOR" | "MASTER" | "DOCTOR" | null;
  } | null;
};

export type TalentRequirement = { id: number; content: string; talentTag: Reference | null };

export type PostingDetail = PostingSummary & {
  sourceUrl: string | null;
  description: string | null;
  requirementStatus: "PENDING" | "DONE" | "FAILED" | null;
  requirements: {
    required: Requirement[];
    preferred: Requirement[];
    talent: TalentRequirement[];
  };
  updatedAt: string | null;
};

export type PostingImportPreview = {
  url: string;
  /** 못 읽은 칸은 null */
  companyName: string | null;
  title: string | null;
  deadline: string | null;
  /** 같은 주소의 수집 공고나 내 공고 */
  existingPostingId: number | null;
};

export type PostingImportRequest = {
  url: string;
  companyName: string;
  title: string;
  /** 없으면 상시 채용 */
  deadline: string | null;
};

export type PostingImport = {
  postingId: number;
  applicationId: number;
  created: boolean;
  reused: boolean;
};
