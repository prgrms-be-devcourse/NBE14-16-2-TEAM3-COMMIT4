import { CareerForm, useCareerProfile } from "@/app/_career/career-form";
import { useOnboarding } from "@/app/_onboarding/onboarding";
import { EmptyState } from "@/components/empty-state";

import { PaneState } from "./pane-state";

/** 커리어 프로필. 아직 저장한 적이 없으면 시작하기로 보낸다. */
export function CareerPane({
  userId,
  onDirtyChange,
}: {
  userId: number;
  onDirtyChange: (dirty: boolean) => void;
}) {
  const { start } = useOnboarding();
  const { profile, error, refetch } = useCareerProfile(userId);
  return (
    <>
      <h2>커리어 프로필</h2>
      <p className="text-sub">추천 공고와 맞춤 요약에 써요. 저장하면 추천을 바로 다시 계산해요.</p>
      {!profile ? (
        <PaneState error={error} onRetry={refetch} />
      ) : profile.updatedAt ? (
        <CareerForm userId={userId} profile={profile} onDirtyChange={onDirtyChange} />
      ) : (
        <EmptyState
          title="아직 커리어 정보가 없어요"
          description="휴대폰 인증을 한 뒤에 넣을 수 있어요."
        >
          <button type="button" className="btn sm primary" onClick={start}>
            시작하기
          </button>
        </EmptyState>
      )}
    </>
  );
}
