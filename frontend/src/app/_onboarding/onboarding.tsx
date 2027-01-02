"use client";

import { useQuery } from "@tanstack/react-query";
import { createContext, type ReactNode, useContext, useId, useMemo, useState } from "react";

import { useLeaveConfirm } from "@/app/_career/use-leave-confirm";
import { PaneState } from "@/app/_mypage/pane-state";
import { Dialog } from "@/components/dialog";
import { useCloseOnBack } from "@/components/use-close-on-back";
import { useSession } from "@/lib/auth/session";

import { onboardingQuery } from "./api";
import { CareerStep } from "./career-step";
import styles from "./onboarding.module.css";
import { PhoneStep } from "./phone-step";
import { usePhoneVerification } from "./use-phone-verification";

type Onboarding = {
  /** 시작하기 창을 연다. 휴대폰을 인증했으면 커리어 정보부터 보여 준다. */
  start: () => void;
  /** 인증한 휴대폰 번호를 바꾸는 창을 연다. */
  changePhone: () => void;
};

/** 창을 한 번 연 것. 다시 열면 새로 만들어서 번호 넣기부터 보여 준다. */
type Request = { userId: number; kind: "start" | "changePhone" };

const OnboardingContext = createContext<Onboarding | null>(null);

/** 시작하기 창을 한 번만 그려 두고 `useOnboarding`으로 연다. */
export function OnboardingProvider({ children }: { children: ReactNode }) {
  const userId = useSession().user?.id;
  const [request, setRequest] = useState<Request | null>(null);
  const onboarding = useMemo<Onboarding>(() => {
    const open = (kind: Request["kind"]) => () => {
      if (userId !== undefined) setRequest({ userId, kind });
    };
    return { start: open("start"), changePhone: open("changePhone") };
  }, [userId]);

  // 로그인이 끝나거나 다른 사람으로 바뀌면 닫는다. 두면 다시 로그인했을 때 저절로 열린다.
  if (request && request.userId !== userId) setRequest(null);

  return (
    <OnboardingContext value={onboarding}>
      {children}
      {userId !== undefined && (
        <OnboardingDialog
          key={userId}
          userId={userId}
          request={request}
          onClose={() => setRequest(null)}
        />
      )}
    </OnboardingContext>
  );
}

/**
 * 시작하기 창을 여는 함수. 커리어 정보가 필요한 기능에서 쓴다.
 *
 * 로그인하지 않았으면 아무 일도 하지 않으므로 `useRequireLogin`으로 감싼다.
 * 예: `onClick={() => requireLogin(start)}`
 */
export function useOnboarding(): Onboarding {
  const onboarding = useContext(OnboardingContext);
  if (!onboarding) {
    throw new Error("useOnboarding은 OnboardingProvider 안에서만 쓸 수 있다");
  }
  return onboarding;
}

function OnboardingDialog({
  userId,
  request,
  onClose,
}: {
  userId: number;
  request: Request | null;
  onClose: () => void;
}) {
  const starting = request?.kind === "start";
  const { data, error, refetch } = useQuery({ ...onboardingQuery(userId), enabled: starting });
  /** 코드를 넣는 데까지 간 창. 닫았다 열면 번호부터 다시 보여 준다. */
  const [askedIn, setAskedIn] = useState<Request | null>(null);
  /** 커리어 정보를 직접 채우는 창. 닫았다 열면 방법 고르기부터 다시 보여 준다. */
  const [fillingIn, setFillingIn] = useState<Request | null>(null);
  const verification = usePhoneVerification({
    userId,
    onCodeReady: () => setAskedIn(request),
    // 시작하기는 진행 상태가 바뀌어 저절로 다음 단계로 넘어간다.
    onVerified: () => !starting && onClose(),
  });
  const { leave, leaveConfirm, onDirtyChange } = useLeaveConfirm();
  useCloseOnBack(!!request, onClose);

  const descriptionId = useId();
  /** 진행 상태를 아직 몰라 어느 단계인지 정하지 못했다. */
  const deciding = starting && !data;
  const careerStep = starting && data?.phoneVerified;
  const filling = !!request && fillingIn === request;
  const closeLabel = starting ? "나중에 하기" : "취소";

  return (
    <>
      <Dialog
        open={!!request}
        onClose={() => leave(onClose)}
        tag={starting && !deciding ? `시작하기 ${careerStep ? 2 : 1} / 2` : undefined}
        title={
          deciding
            ? "시작하기"
            : !careerStep
              ? "휴대폰 인증"
              : filling
                ? "커리어 정보를 골라 주세요"
                : "커리어 정보를 알려 주세요"
        }
        describedBy={deciding ? undefined : descriptionId}
      >
        {careerStep ? (
          <CareerStep
            userId={userId}
            filling={filling}
            onFill={() => setFillingIn(request)}
            onBack={() => leave(() => setFillingIn(null))}
            onDirtyChange={onDirtyChange}
            descriptionId={descriptionId}
            onClose={onClose}
          />
        ) : deciding ? (
          <div className="col">
            <PaneState error={error} onRetry={refetch} />
            <div className={`row ${styles.actions}`}>
              <button type="button" className="btn" onClick={onClose}>
                {closeLabel}
              </button>
            </div>
          </div>
        ) : (
          <PhoneStep
            verification={verification}
            askCode={!!request && askedIn === request}
            description={
              starting
                ? "커리어 정보를 넣기 전에 휴대폰 번호를 확인해요. 인증해야 다음 단계로 넘어가요."
                : "새 번호로 인증하면 번호가 바뀌어요."
            }
            descriptionId={descriptionId}
            closeLabel={closeLabel}
            onClose={onClose}
          />
        )}
      </Dialog>
      {leaveConfirm}
    </>
  );
}
