import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";
import { SessionProvider } from "@/lib/auth/session";

import { posting } from "../_lib/fixture";
import type { PostingDetail } from "../_lib/types";
import { JobDetail } from "./job-detail";

const NOW = new Date("2027-01-01T00:00:00+09:00");
const html = (over: Partial<PostingDetail> = {}) =>
  renderToStaticMarkup(
    <QueryClientProvider client={new QueryClient()}>
      <SessionProvider>
        <ToastProvider>
          <LoginPromptProvider>
            <JobDetail posting={posting(over)} now={NOW} />
          </LoginPromptProvider>
        </ToastProvider>
      </SessionProvider>
    </QueryClientProvider>,
  );

// 로그인 안내 창이 쓴다. 앱 밖에서는 라우터가 없다.
vi.mock("next/navigation", () => ({ useRouter: () => ({}) }));

const GUIDE = "자세한 내용은 회사 채용 페이지에서 볼 수 있어요";
const SOURCE = "출처: 공공데이터포털(재정경제부)";

describe("공고 상세", () => {
  it("회사, 설명줄, 마감일, 기술, 내 지원 상태와 목록 링크를 보여 준다", () => {
    const page = html({
      experience: "신입",
      region: { id: 1, name: "서울" },
      deadline: "2027-01-07",
      skills: [{ id: 1, name: "Java" }],
      myApplication: { id: 3, status: "PREPARING" },
    });
    expect(page).toContain("<h1>채움소프트</h1>");
    expect(page).toContain("백엔드 개발자 · 신입 · 서울</p>");
    expect(page).toContain("D-6");
    expect(page).toContain("1월 7일 (목)");
    expect(page).toContain('<span class="tag">Java</span>');
    expect(page).toContain("준비 중");
    expect(page).toContain('href="/jobs"');
  });

  it("로그인 전 담기 버튼은 누를 수 있고 자물쇠가 붙는다", () => {
    const page = html();
    expect(page).toMatch(/<button[^>]*aria-pressed="false"[^>]*>☆ 담기<span class="lock"/);
    expect(page).not.toContain(' disabled=""');
    expect(page).toContain(">맞춤 서류 분석하기<");
  });

  it("맞춤 요약을 설명줄 아래, 공고 내용 위에 두고 분석 버튼은 그 안에 둔다", () => {
    const page = html();
    const summary = page.indexOf(">맞춤 요약</h2>");
    expect(summary).toBeGreaterThan(page.indexOf(">목록</a>"));
    expect(page.indexOf(">원문</h3>")).toBeGreaterThan(summary);
    expect(page.indexOf(">맞춤 서류 분석하기<")).toBeGreaterThan(summary);
    expect(page.split(">맞춤 서류 분석하기<")).toHaveLength(2);
  });

  it("본문이 없으면 정리 중이어도 원문 안내를 보여 준다", () => {
    const page = html({ requirementStatus: "PENDING" });
    expect(page).toContain(GUIDE);
    expect(page).toContain(">원문 보기</a>");
    expect(page).not.toContain("정리하고 있어요");
  });

  it("요건은 있고 본문이 없으면 요건과 원문 안내를 함께 보여 준다", () => {
    const page = html({
      requirementStatus: "DONE",
      requirements: {
        required: [{ id: 1, content: "Java 개발 경험", criteria: null }],
        preferred: [],
        talent: [],
      },
    });
    expect(page).toContain("Java 개발 경험");
    expect(page).toContain(GUIDE);
  });

  it("본문이 있으면 원문 주소를 새 창 링크로 보여 준다", () => {
    const page = html({ description: "서버를 만듭니다" });
    expect(page).not.toContain(GUIDE);
    expect(page).toMatch(
      /<a [^>]*href="https:\/\/example.com\/jobs\/7" target="_blank" rel="noopener noreferrer">https:\/\/example.com\/jobs\/7<\/a>/,
    );
    expect(page).not.toContain(SOURCE);
  });

  it("공공기관 공고는 원문 링크 옆에 출처를 적는다", () => {
    const sourceUrl = "https://job.alio.go.kr/recruitview.do?idx=1";
    expect(html({ sourceUrl })).toContain(SOURCE);
    expect(html({ sourceUrl, description: "본문" })).toContain(SOURCE);
  });

  it("서울교육일자리포털 공고는 원문 링크 옆에 출처를 적는다", () => {
    const sourceUrl = "https://work.sen.go.kr/work/search/recInfo/BD_selectRecDetail.do?q_rcrtSn=1";
    const page = html({ sourceUrl });
    expect(page).toContain("출처: 공공데이터포털(서울특별시교육청)");
    expect(page).not.toContain(SOURCE);
  });

  it("회원이 가져온 공고나 수집기가 만들지 않는 주소에는 출처 없이 링크만 보여 준다", () => {
    const alio = "https://job.alio.go.kr/recruitview.do?idx=1";
    const seoul = "https://work.sen.go.kr/work/search/recInfo/BD_selectRecDetail.do?q_rcrtSn=1";
    const cases: Partial<PostingDetail>[] = [
      { sourceUrl: alio, sourceType: "USER" },
      { sourceUrl: seoul, sourceType: "USER" },
      { sourceUrl: "https://job.alio.go.kr/other.do?idx=1" },
      { sourceUrl: "https://job.alio.go.kr/recruitview.do?idx=abc" },
      { sourceUrl: "https://work.sen.go.kr/work/other.do?q_rcrtSn=1" },
      { sourceUrl: `${seoul}&menu=2` },
    ];
    for (const over of cases) {
      const page = html(over);
      expect(page).toContain(">원문 보기</a>");
      expect(page).not.toContain("출처: 공공데이터포털");
    }
  });

  it("http(s) 가 아닌 주소는 링크로 만들지 않는다", () => {
    for (const sourceUrl of ["javascript:alert(1)", "removed:7", null]) {
      const page = html({ sourceUrl });
      expect(page).not.toContain('target="_blank"');
      expect(page).not.toContain("javascript:");
    }
  });

  it("마감되거나 내려간 공고도 원문 링크를 보여 주고, 내려간 것은 알린다", () => {
    expect(html({ status: "CLOSED" })).toContain(">원문 보기</a>");
    const removed = html({ status: "CLOSED", sourceRemoved: true });
    expect(removed).toContain("원문이 내려간 공고예요. 링크가 안 열릴 수 있어요");
    expect(removed).toContain(">원문 보기</a>");
    expect(html()).not.toContain("원문이 내려간");
  });
});
