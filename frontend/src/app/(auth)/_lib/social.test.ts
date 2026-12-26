// @vitest-environment jsdom
import { afterEach, describe, expect, it } from "vitest";

import { beginSocialLogin, type Provider, PROVIDERS } from "./social";

afterEach(() => {
  sessionStorage.clear();
});

function start(provider: Provider) {
  PROVIDERS[provider].clientId = "app-key";
  return new URL(beginSocialLogin(provider)!).searchParams;
}

describe("소셜 로그인 창의 주소", () => {
  it("구글은 누를 때마다 계정을 고르게 한다", () => {
    const query = start("google");
    expect(query.get("prompt")).toBe("select_account");
    expect(query.get("scope")).toBe("openid email profile");
  });

  it("카카오와 네이버에는 구글의 값을 보내지 않는다", () => {
    for (const provider of ["kakao", "naver"] as const) {
      const query = start(provider);
      expect(query.has("prompt")).toBe(false);
      expect(query.has("scope")).toBe(false);
    }
  });
});
