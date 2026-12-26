import { ApiError } from "@/lib/api/client";
import { isTimeout } from "@/lib/api/request";

import { isProvider, PROVIDERS } from "./social";

/** 알림 글로 보여 줄 에러 문구. 입력칸 오류는 첫 번째 것을 보여 준다. */
export function errorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "잠시 뒤에 다시 시도해 주세요";
  const provider = String(error.details.provider ?? "").toLowerCase();
  if (isProvider(provider)) {
    const { name } = PROVIDERS[provider];
    return `${name} 계정으로 가입한 이메일이에요. ${name}로 로그인해 주세요.`;
  }
  return error.fieldErrors[0]?.reason ?? error.message;
}

/** 가입하다 난 에러. 답만 늦은 것이면 계정은 만들어졌을 수 있다. */
export function signupErrorMessage(error: unknown): string {
  return isTimeout(error)
    ? "서버가 답하지 않아요. 가입이 끝났을 수 있으니 로그인해 확인해 주세요."
    : errorMessage(error);
}

/** 메일을 보내다 난 에러. 서버 쪽 문제면 무엇이 안 됐는지 알 수 있게 바꿔 말한다. */
export function mailErrorMessage(error: unknown): string {
  return error instanceof ApiError && error.status >= 500
    ? "메일을 보내지 못했어요. 잠시 뒤에 다시 시도해 주세요."
    : errorMessage(error);
}
