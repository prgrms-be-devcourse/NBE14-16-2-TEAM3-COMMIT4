import { useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";

import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { useSubmit } from "@/app/(auth)/_lib/use-submit";
import { useToast } from "@/components/toast";
import { ApiError } from "@/lib/api/client";
import { isTimeout } from "@/lib/api/request";
import { accountQuery, fetchAccount } from "@/lib/auth/account";
import { isSessionChanged, requireSameUser } from "@/lib/auth/token";

import { onboardingQuery, sendPhoneCode, verifyPhone } from "./api";
import { formatPhoneNumber } from "./phone-number";

/** 코드를 쓸 수 있는 시간(명세 0-A) */
const CODE_MS = 3 * 60 * 1000;

/**
 * 코드를 보낸 번호. 답을 받지 못해 언제 갔는지, 가기는 했는지 모르면 `expiresAt`은 null,
 * 시간이 남았어도 쓸 수 없게 됐으면 0
 */
type Sent = { phoneNumber: string; expiresAt: number | null };

const hasCode = (error: unknown, code: string) => error instanceof ApiError && error.code === code;

/**
 * 휴대폰 코드를 보내고 확인한다. 창을 닫아도 보낸 번호를 기억해서, 다시 열어 같은 번호를 넣으면
 * 받은 코드를 그대로 쓸 수 있다.
 */
export function usePhoneVerification({
  userId,
  onCodeReady,
  onVerified,
}: {
  userId: number;
  /** 코드를 넣을 차례가 됐을 때 */
  onCodeReady: () => void;
  onVerified: () => void;
}) {
  const queryClient = useQueryClient();
  const toast = useToast();
  /** 번호 칸에 친 글자. 보내는 사이에 창을 닫았다 열어도 남는다. */
  const [typed, setTyped] = useState("");
  const [sent, setSent] = useState<Sent | null>(null);
  /** 코드를 보낸 횟수. 새 코드를 보냈을 때만 코드 칸을 비우는 데 쓴다. */
  const [sentCount, setSentCount] = useState(0);
  /** 인증 요청의 답을 받지 못해 이미 인증됐는지 모른다. */
  const unsureVerified = useRef(false);

  const expireCode = () => setSent((current) => current && { ...current, expiresAt: 0 });

  function codeReady(next: Sent) {
    setSent(next);
    onCodeReady();
  }

  const sending = useSubmit({
    send: async (phoneNumber: string) => {
      // 서버보다 늦게 끝난 것으로 보이지 않게 보내기 전부터 센다.
      const expiresAt = Date.now() + CODE_MS;
      await sendPhoneCode(userId, phoneNumber);
      return { phoneNumber, expiresAt };
    },
    onSuccess: (next) => {
      unsureVerified.current = false;
      const again = sent?.phoneNumber === next.phoneNumber;
      setSentCount((count) => count + 1);
      codeReady(next);
      toast(again ? "인증 코드를 다시 보냈어요" : "인증 코드를 보냈어요");
    },
    onError: (error, phoneNumber) => {
      if (isSessionChanged(error)) return;
      const lost = isTimeout(error) || hasCode(error, "NETWORK_ERROR");
      if (lost) setSent({ phoneNumber, expiresAt: null });
      if (isTimeout(error)) {
        return toast("서버가 답하지 않아요. 문자가 왔을 수 있으니 다시 눌러 주세요.");
      }
      if (!hasCode(error, "TOO_MANY_REQUESTS")) {
        const failed = error instanceof ApiError && error.status >= 500;
        // 서버가 새 코드를 저장한 뒤에 실패했을 수 있다. 그러면 앞의 코드는 이미 쓸 수 없다.
        if (failed) expireCode();
        return toast(
          failed ? "문자를 보내지 못했어요. 잠시 뒤에 다시 시도해 주세요." : errorMessage(error),
        );
      }
      // 1분 안에 보낸 것이 있다. 이 번호로 보냈는지 모르면(답을 못 받았거나 새로고침함) 코드를 받아 본다.
      if (sent && (sent.phoneNumber !== phoneNumber || sent.expiresAt !== null)) {
        return toast("1분에 한 번만 보낼 수 있어요. 잠시 뒤에 다시 시도해 주세요.");
      }
      codeReady({ phoneNumber, expiresAt: null });
      toast("조금 전에 받은 코드가 있으면 넣어 주세요. 없으면 1분 뒤에 다시 받아 주세요.");
    },
  });

  async function verify({ phoneNumber, code }: { phoneNumber: string; code: string }) {
    try {
      await verifyPhone(userId, phoneNumber, code);
    } catch (error) {
      if (isSessionChanged(error)) throw error;
      const lost =
        isTimeout(error) ||
        (error instanceof ApiError && (error.code === "NETWORK_ERROR" || error.status >= 500));
      if (lost) unsureVerified.current = true;
      const used = hasCode(error, "VERIFICATION_CODE_EXPIRED") && unsureVerified.current;
      // 답만 못 받고 인증은 끝났을 수 있다. 맞은 코드는 다시 쓸 수 없으니 저장된 번호로 확인한다.
      const verified = (lost || used) && (await isVerified(phoneNumber));
      requireSameUser(userId);
      if (!verified) throw error;
    }
  }

  async function isVerified(phoneNumber: string) {
    try {
      const account = await fetchAccount();
      return (
        account.id === userId &&
        account.phoneVerified &&
        account.phoneNumber === formatPhoneNumber(phoneNumber)
      );
    } catch {
      return false;
    }
  }

  async function updateAccount(phoneNumber: string) {
    const { queryKey } = accountQuery(userId);
    // 처음 받는 중이면 `invalidateQueries`가 그 조회의 답(인증 전)을 그대로 쓰므로 먼저 취소한다.
    await queryClient.cancelQueries({ queryKey });
    queryClient.setQueryData(
      queryKey,
      (old) => old && { ...old, phoneVerified: true, phoneNumber: formatPhoneNumber(phoneNumber) },
    );
    await queryClient.invalidateQueries({ queryKey });
  }

  const verifying = useSubmit({
    send: verify,
    onSuccess: (_data, { phoneNumber }) => {
      const { queryKey } = onboardingQuery(userId);
      queryClient.setQueryData(queryKey, (old) => old && { ...old, phoneVerified: true });
      void queryClient.invalidateQueries({ queryKey });
      void updateAccount(phoneNumber);
      setSent(null);
      setTyped("");
      unsureVerified.current = false;
      onVerified();
      toast("휴대폰 번호를 인증했어요");
    },
    onError: (error) => {
      if (isSessionChanged(error)) return;
      if (hasCode(error, "VERIFICATION_CODE_EXPIRED")) {
        expireCode();
      }
      toast(
        isTimeout(error)
          ? "서버가 답하지 않아요. 인증이 끝났을 수 있으니 다시 눌러 주세요."
          : errorMessage(error),
      );
    },
  });

  return {
    typed,
    setTyped,
    sent,
    sentCount,
    busy: sending.busy || verifying.busy,
    /** 쓸 수 있는 코드를 이 번호로 이미 보냈으면 다시 보내지 않는다. */
    requestCode(phoneNumber: string) {
      if (sent?.phoneNumber === phoneNumber && sent.expiresAt && sent.expiresAt > Date.now()) {
        return onCodeReady();
      }
      sending.submit(phoneNumber);
    },
    resend: () => sent && sending.submit(sent.phoneNumber),
    verify: (code: string) => sent && verifying.submit({ phoneNumber: sent.phoneNumber, code }),
  };
}
