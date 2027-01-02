import { CareerForm, useCareerProfile } from "@/app/_career/career-form";
import { PaneState } from "@/app/_mypage/pane-state";

import { focusOnMount } from "./focus-on-mount";
import styles from "./onboarding.module.css";

/** 시작하기 2/2. 채우는 방법을 고르고, 직접 채우기를 누르면 양식을 보여 준다. */
export function CareerStep({
  userId,
  filling,
  onFill,
  onBack,
  onDirtyChange,
  descriptionId,
  onClose,
}: {
  userId: number;
  /** 직접 채우기를 골랐는지 */
  filling: boolean;
  onFill: () => void;
  onBack: () => void;
  onDirtyChange: (dirty: boolean) => void;
  descriptionId: string;
  onClose: () => void;
}) {
  return (
    <div className="col">
      <p id={descriptionId} className="text-sub">
        {filling
          ? "마이페이지의 커리어 프로필에서 언제든 고칠 수 있어요."
          : "추천 공고와 맞춤 요약에 써요."}
      </p>
      {filling ? (
        <FillIn userId={userId} onBack={onBack} onDirtyChange={onDirtyChange} onDone={onClose} />
      ) : (
        <>
          {/* 앞의 두 방법은 이력서로 채우기(CM4-88)가 생기면 잇는다. */}
          <div className={`option-card ${styles.notReady}`}>
            <b>
              이력서 새로 올려 채우기 <span className="tag">준비 중</span>
            </b>
            <span className="text-sub">
              파일을 고르면 AI가 읽어서 채우고, 베이스 이력서로 등록해요.
            </span>
          </div>
          <div className={`option-card ${styles.notReady}`}>
            <b>
              올려 둔 문서로 채우기 <span className="tag">준비 중</span>
            </b>
            <span className="text-sub">고른 이력서가 베이스 이력서가 돼요.</span>
          </div>
          <button ref={focusOnMount} type="button" className="option-card" onClick={onFill}>
            <b>직접 채우기</b>
            <span className="text-sub">항목을 하나씩 골라요.</span>
          </button>
          <div className={`row ${styles.actions}`}>
            <button type="button" className="btn" onClick={onClose}>
              나중에 하기
            </button>
          </div>
        </>
      )}
    </div>
  );
}

function FillIn({
  userId,
  onBack,
  onDirtyChange,
  onDone,
}: {
  userId: number;
  onBack: () => void;
  onDirtyChange: (dirty: boolean) => void;
  onDone: () => void;
}) {
  const { profile, error, refetch } = useCareerProfile(userId);
  return profile ? (
    <CareerForm
      userId={userId}
      profile={profile}
      onDirtyChange={onDirtyChange}
      onboarding={{ onBack, onDone }}
    />
  ) : (
    <>
      <PaneState error={error} onRetry={refetch} />
      <div className={`row ${styles.actions}`}>
        <button ref={focusOnMount} type="button" className="btn" onClick={onBack}>
          이전
        </button>
      </div>
    </>
  );
}
