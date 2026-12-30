"use client";

import { useOnboarding } from "@/app/_onboarding/onboarding";
import { EmptyState } from "@/components/empty-state";
import { useGoToLogin } from "@/lib/auth/use-go-to-login";

/** 추천 공고나 담은 공고 보기를 쓸 수 없을 때의 안내: 로그인 전 */
export function LoginNeeded({
  description = "로그인하면 내 서류와 맞는 공고를 볼 수 있어요.",
}: {
  description?: string;
}) {
  const goToLogin = useGoToLogin();
  return (
    <EmptyState title="로그인이 필요한 기능이에요" description={description}>
      <button type="button" className="btn sm primary" onClick={() => goToLogin("/login")}>
        로그인
      </button>
      <button type="button" className="btn sm" onClick={() => goToLogin("/signup")}>
        회원가입
      </button>
    </EmptyState>
  );
}

/** 직무, 연차, 기술을 다 채우지 않았을 때. 채우고 저장하면 목록을 새로 받아 추천 공고가 나온다. */
export function CareerNeeded() {
  const { start } = useOnboarding();
  return (
    <EmptyState
      title="커리어 정보를 넣으면 볼 수 있어요"
      description="관심 직무, 경력 연차, 기술을 알려 주면 맞는 공고를 골라 줘요."
    >
      <button type="button" className="btn sm primary" onClick={start}>
        입력하기
      </button>
    </EmptyState>
  );
}
