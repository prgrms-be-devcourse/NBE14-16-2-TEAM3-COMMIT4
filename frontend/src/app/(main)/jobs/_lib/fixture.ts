// 테스트에서 함께 쓰는 지어낸 공고. 빈 칸이 많은 수집 공고가 기본이다.
import type { PostingDetail } from "./types";

export function posting(over: Partial<PostingDetail> = {}): PostingDetail {
  return {
    id: 7,
    company: { id: 1, name: "채움소프트", logoUrl: null, companySize: null },
    title: "백엔드 개발자",
    jobCategory: null,
    experience: null,
    minCareerYears: null,
    maxCareerYears: null,
    region: null,
    skills: [],
    deadline: null,
    status: "OPEN",
    sourceType: "CRAWLED",
    isNew: false,
    sourceRemoved: false,
    myApplication: null,
    recommendation: null,
    sourceUrl: "https://example.com/jobs/7",
    description: null,
    requirementStatus: "PENDING",
    requirements: { required: [], preferred: [], talent: [] },
    updatedAt: null,
    ...over,
  };
}
