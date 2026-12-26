import { EmptyState } from "@/components/empty-state";

/** 커리어 프로필. 자리만 잡아 둔다. 안쪽은 커리어 정보 화면을 맡은 사람이 채운다. */
export function CareerPane() {
  return (
    <>
      <h2>커리어 프로필</h2>
      <p className="text-sub">추천 공고와 맞춤 요약에 써요. 저장하면 추천을 바로 다시 계산해요.</p>
      <EmptyState
        title="아직 준비 중이에요"
        description="곧 여기에서 커리어 정보를 고칠 수 있어요."
      />
    </>
  );
}
