"use client";

import { EmptyState } from "@/components/empty-state";
import { useGoToLogin } from "@/lib/auth/use-go-to-login";

/** 추천 공고 보기를 쓸 수 없을 때의 안내: 로그인 전 */
export function LoginNeeded() {
  const goToLogin = useGoToLogin();
  return (
    <EmptyState
      title="로그인이 필요한 기능이에요"
      description="로그인하면 내 서류와 맞는 공고를 볼 수 있어요."
    >
      <button type="button" className="btn sm primary" onClick={() => goToLogin("/login")}>
        로그인
      </button>
      <button type="button" className="btn sm" onClick={() => goToLogin("/signup")}>
        회원가입
      </button>
    </EmptyState>
  );
}

/** 직무, 연차, 기술을 다 채우지 않았을 때. 입력 화면이 생기면 '입력하기' 버튼을 여기에 둔다. */
export function CareerNeeded() {
  return (
    <EmptyState
      title="커리어 정보를 넣으면 볼 수 있어요"
      description="관심 직무, 경력 연차, 기술을 알려 주면 맞는 공고를 골라 줘요."
    />
  );
}
