import { apiFetch } from "@/lib/api/client";
import { SLOW_TIMEOUT_MS } from "@/lib/api/request";
import type { SessionUser } from "@/lib/auth/session";
import { requestLogin } from "@/lib/auth/token";

import type { Provider } from "./social";

export type Agreements = {
  service: boolean;
  privacy: boolean;
  recommendNotification: boolean;
};

export type LoginResponse = { accessToken: string; user: SessionUser };

/** 처음 온 소셜 사용자. 가입을 마쳐야 한다(명세 1-6). */
export type SocialSignupRequired = {
  signupRequired: true;
  signupToken: string;
  email: string;
  suggestedNickname: string | null;
  emailVerificationRequired: boolean;
};

const post = <T>(path: string, body: unknown) =>
  apiFetch<T>(path, {
    method: "POST",
    body: JSON.stringify(body),
    timeoutMs: SLOW_TIMEOUT_MS,
  });

/** 성공하면 로그인되는 요청 */
const postLogin = <T>(path: string, body: unknown) =>
  requestLogin<T>(path, { method: "POST", body: JSON.stringify(body) });

/** 1-1 */
export const sendEmailCode = (email: string) => post<void>("/auth/email-codes", { email });

/** 1-2 */
export const signup = (body: {
  email: string;
  emailCode: string;
  nickname: string;
  password: string;
  passwordConfirm: string;
  agreements: Agreements;
}) => postLogin<LoginResponse>("/auth/signup", body);

/** 1-3 */
export const login = (body: { email: string; password: string }) =>
  postLogin<LoginResponse>("/auth/login", body);

/** 1-6 */
export const socialLogin = (
  provider: Provider,
  body: { authorizationCode: string; redirectUri: string; state: string },
) =>
  postLogin<({ signupRequired: false } & LoginResponse) | SocialSignupRequired>(
    `/auth/social/${provider}`,
    body,
  );

/** 1-7. `emailCode`는 `emailVerificationRequired`일 때만 넣는다. */
export const socialSignup = (body: {
  signupToken: string;
  emailCode?: string;
  nickname: string;
  agreements: Agreements;
}) => postLogin<LoginResponse>("/auth/social/signup", body);

/** 1-8 */
export const requestPasswordReset = (email: string) =>
  post<void>("/auth/password-reset", { email });

/** 1-9 */
export const resetPassword = (body: {
  token: string;
  newPassword: string;
  newPasswordConfirm: string;
}) => post<void>("/auth/password-reset/confirm", body);
