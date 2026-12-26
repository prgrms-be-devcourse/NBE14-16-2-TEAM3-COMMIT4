import { EmptyState } from "@/components/empty-state";

import { focusOnMount } from "./focus-on-mount";
import styles from "./onboarding.module.css";

/** 시작하기 2/2. 자리만 잡아 둔다. 안쪽은 커리어 정보 화면을 맡은 사람이 채운다. */
export function CareerStep({
  descriptionId,
  onClose,
}: {
  descriptionId: string;
  onClose: () => void;
}) {
  return (
    <div className="col">
      <p id={descriptionId} className="text-sub">
        추천 공고와 맞춤 요약에 써요.
      </p>
      <EmptyState
        title="아직 준비 중이에요"
        description="곧 여기에서 커리어 정보를 넣을 수 있어요."
      />
      <div className={`row ${styles.actions}`}>
        <button ref={focusOnMount} type="button" className="btn" onClick={onClose}>
          나중에 하기
        </button>
      </div>
    </div>
  );
}
