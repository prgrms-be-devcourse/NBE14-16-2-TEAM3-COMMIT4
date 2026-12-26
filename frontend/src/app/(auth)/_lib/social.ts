import { ApiError } from "@/lib/api/client";
import { currentNext } from "@/lib/auth/next-path";
import { startSession } from "@/lib/auth/token";

import { socialLogin, type SocialSignupRequired } from "./api";

export type Provider = "kakao" | "naver" | "google";

// NEXT_PUBLIC_ 값은 빌드할 때 글자 그대로 바뀌므로 이름을 하나씩 적어야 한다.
export const PROVIDERS: Record<
  Provider,
  { name: string; url: string; clientId: string | undefined; extra?: Record<string, string> }
> = {
  kakao: {
    name: "카카오",
    url: "https://kauth.kakao.com/oauth/authorize",
    clientId: process.env.NEXT_PUBLIC_KAKAO_CLIENT_ID,
  },
  naver: {
    name: "네이버",
    url: "https://nid.naver.com/oauth2.0/authorize",
    clientId: process.env.NEXT_PUBLIC_NAVER_CLIENT_ID,
  },
  google: {
    name: "구글",
    url: "https://accounts.google.com/o/oauth2/v2/auth",
    clientId: process.env.NEXT_PUBLIC_GOOGLE_CLIENT_ID,
    // 고르게 하지 않으면 구글은 앞서 쓴 계정으로 바로 넘어가, 잘못 고른 계정을 바꿀 수 없다.
    extra: { scope: "openid email profile", prompt: "select_account" },
  },
};

export function isProvider(value: string): value is Provider {
  return Object.hasOwn(PROVIDERS, value);
}

const storageKey = (provider: Provider) => `oauth:${provider}`;
const redirectUri = (provider: Provider) => `${window.location.origin}/oauth/${provider}`;

/**
 * 소셜 로그인 창의 주소를 만든다. 앱 키가 없으면 null.
 *
 * 시도마다 새 `state`를 만들어 이 탭에만 적어 둔다. 돌아왔을 때 다르면 내가 시작한 로그인이 아니다.
 * (남이 자기 계정의 코드를 담은 링크로 나를 그 계정에 로그인시키는 일을 막는다.)
 *
 * @throws {ApiError} 브라우저가 저장소를 막아 적어 두지 못했을 때. 돌아와도 확인할 수 없으므로 보내지 않는다.
 */
export function beginSocialLogin(provider: Provider): string | null {
  const { url, clientId, extra } = PROVIDERS[provider];
  if (!clientId) return null;
  const state = Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) =>
    byte.toString(16).padStart(2, "0"),
  ).join("");
  try {
    sessionStorage.setItem(storageKey(provider), JSON.stringify({ state, next: currentNext() }));
  } catch {
    throw storageBlocked();
  }
  const query = new URLSearchParams({
    response_type: "code",
    client_id: clientId,
    redirect_uri: redirectUri(provider),
    state,
    ...extra,
  });
  return `${url}?${query}`;
}

function storageBlocked() {
  return new ApiError(
    0,
    "STORAGE_BLOCKED",
    "브라우저가 이 사이트의 저장소를 막고 있어 소셜 로그인을 할 수 없어요. 브라우저 설정에서 허용해 주세요.",
  );
}

export type SocialResult =
  | { type: "signedIn"; next: string | null }
  | { type: "signup"; next: string | null; signup: SocialSignupRequired }
  | { type: "cancelled"; next: string | null }
  | { type: "failed"; next: string | null; error: unknown };

let inFlight: { key: string; result: Promise<SocialResult> } | null = null;

/**
 * 소셜 로그인 창에서 돌아온 주소로 로그인을 마친다.
 *
 * 인가 코드와 `state`는 한 번만 쓸 수 있다. 개발 모드에서는 effect가 두 번 돌기 때문에,
 * 같은 주소로 진행 중인 것이 있으면 그 결과를 함께 쓴다.
 */
export function finishSocialLogin(provider: Provider, query: string): Promise<SocialResult> {
  const key = `${provider}?${query}`;
  if (inFlight?.key === key) return inFlight.result;
  const result = finish(provider, new URLSearchParams(query)).finally(() => {
    if (inFlight?.key === key) inFlight = null;
  });
  inFlight = { key, result };
  return result;
}

async function finish(provider: Provider, params: URLSearchParams): Promise<SocialResult> {
  let saved: ReturnType<typeof takeAttempt>;
  try {
    saved = takeAttempt(provider);
  } catch {
    return { type: "failed", next: null, error: storageBlocked() };
  }
  const next = saved?.next ?? null;
  const state = params.get("state");
  if (!saved || !state || state !== saved.state) {
    const error = new ApiError(0, "STATE_MISMATCH", "로그인을 처음부터 다시 해 주세요.");
    return { type: "failed", next, error };
  }
  const code = params.get("code");
  if (!code) return { type: "cancelled", next };

  try {
    const response = await socialLogin(provider, {
      authorizationCode: code,
      redirectUri: redirectUri(provider),
      state,
    });
    if (response.signupRequired) return { type: "signup", next, signup: response };
    startSession(response);
    return { type: "signedIn", next };
  } catch (error) {
    return { type: "failed", next, error };
  }
}

/** 적어 둔 `state`를 꺼내면서 지운다. 같은 주소를 다시 열어도 쓸 수 없다. 저장소가 막혀 있으면 예외가 난다. */
function takeAttempt(provider: Provider): { state: string; next: string | null } | null {
  const saved = sessionStorage.getItem(storageKey(provider));
  sessionStorage.removeItem(storageKey(provider));
  try {
    return saved ? JSON.parse(saved) : null;
  } catch {
    return null;
  }
}
