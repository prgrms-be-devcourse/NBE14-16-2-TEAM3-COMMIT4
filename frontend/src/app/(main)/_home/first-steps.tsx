import Link from "next/link";
import type { ReactNode } from "react";

import type { Home, Step, StepKey } from "./api";
import styles from "./home.module.css";

type Actions = { onUpload: () => void; onCareer: () => void; onSchedule: () => void };

const STEPS: Record<
  StepKey,
  { title: string; description: string; action: (actions: Actions, step: Step) => ReactNode }
> = {
  UPLOAD_RESUME: {
    title: "이력서 올리기",
    description: "올리면 공고와 바로 비교하고 추천 공고를 골라 줘요",
    action: ({ onUpload }) => (
      <button type="button" className="btn sm primary" onClick={onUpload}>
        올리기
      </button>
    ),
  },
  CAREER_PROFILE: {
    title: "커리어 정보 입력",
    description: "관심 직무, 연차, 스킬을 알려 주면 추천이 정확해져요",
    action: ({ onCareer }) => (
      <button type="button" className="btn sm" onClick={onCareer}>
        입력하기
      </button>
    ),
  },
  SAVE_POSTING: {
    title: "공고 담기",
    description: "담은 공고는 지원 현황의 준비 중과 달력에 들어가요",
    action: () => (
      <Link href="/jobs" className="btn sm">
        공고 보기
      </Link>
    ),
  },
  ADD_SCHEDULE: {
    title: "일정 등록",
    description: "면접과 코딩 테스트 날짜를 담은 공고에 달아 둬요",
    action: ({ onSchedule }, { blockedReason }) =>
      blockedReason === "NO_SAVED_POSTING" ? (
        <span className="text-sub">공고를 먼저 담아 주세요</span>
      ) : (
        <button type="button" className="btn sm" onClick={onSchedule}>
          등록하기
        </button>
      ),
  },
};

export function FirstSteps({
  onboarding: { steps, doneCount },
  ...actions
}: { onboarding: Home["onboarding"] } & Actions) {
  return (
    <section className="card" aria-labelledby="home-first-steps">
      <div className={`row between wrap ${styles.head}`}>
        <h2 id="home-first-steps">처음이라면 이것부터</h2>
        <span className="tag is-match">
          {doneCount} / {steps.length} 완료
        </span>
      </div>
      {steps.map((step, index) => {
        const { title, description, action } = STEPS[step.key];
        return (
          <div key={step.key} className="list-row">
            <span className={step.done ? "step-dot is-ok" : "step-dot"} aria-hidden="true">
              {step.done ? "✓" : index + 1}
            </span>
            <div className="grow">
              <b>{title}</b>
              <div className="text-sub">{description}</div>
            </div>
            {step.done ? <span className="text-sub">완료</span> : action(actions, step)}
          </div>
        );
      })}
    </section>
  );
}
