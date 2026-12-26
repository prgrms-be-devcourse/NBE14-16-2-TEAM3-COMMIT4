const AUTH_PATHS = ["/login", "/signup", "/password-reset", "/oauth"];

function isAuthPath(pathname: string) {
  return AUTH_PATHS.some((path) => pathname === path || pathname.startsWith(`${path}/`));
}

/** 로그인한 뒤 돌아갈 주소. 로그인 화면들 사이를 오갈 때는 있던 `next`를 넘긴다. 없으면 null. */
export function currentNext(): string | null {
  const { pathname, search } = window.location;
  return isAuthPath(pathname) ? new URLSearchParams(search).get("next") : pathname + search;
}

/**
 * `next`가 우리 화면의 주소일 때만 돌려주고, 아니면 홈을 돌려준다.
 *
 * 주소창의 값이라 누구나 바꿔 링크를 만들 수 있다. 로그인한 사람을 다른 사이트로 보내지 않게 한다.
 */
export function safeNext(next: string | null): string {
  if (!next?.startsWith("/")) return "/";
  let url: URL;
  try {
    url = new URL(next, window.location.origin);
  } catch {
    return "/";
  }
  // "/.//evil.com"은 우리 주소로 읽히지만 pathname이 "//evil.com"이 된다.
  const outside = url.origin !== window.location.origin || url.pathname.startsWith("//");
  return outside || isAuthPath(url.pathname) ? "/" : url.pathname + url.search + url.hash;
}
