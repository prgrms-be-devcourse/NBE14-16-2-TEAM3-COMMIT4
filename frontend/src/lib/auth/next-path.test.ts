// @vitest-environment jsdom
import { afterEach, describe, expect, it } from "vitest";

import { currentNext, safeNext } from "./next-path";

afterEach(() => window.history.replaceState(null, "", "/"));

describe("safeNext", () => {
  it.each(["/", "/jobs", "/jobs?q=%EC%84%9C%EB%B2%84#top"])(
    "우리 주소 %s는 그대로 쓴다",
    (next) => {
      expect(safeNext(next)).toBe(next);
    },
  );

  it.each([
    null,
    "",
    "jobs",
    "https://evil.com",
    "//evil.com",
    "/\\evil.com",
    "/\t/evil.com",
    "/.//evil.com",
    "/jobs/..//evil.com",
    "//",
    "javascript:alert(1)",
    "/login",
    "/login?next=/login",
    "/signup",
    "/password-reset?token=a",
    "/oauth/kakao?code=a",
    "/jobs/../login",
  ])("%s이면 홈으로 보낸다", (next) => {
    expect(safeNext(next)).toBe("/");
  });
});

describe("currentNext", () => {
  it.each([
    ["/jobs?q=a", "/jobs?q=a"],
    ["/login?next=%2Fjobs", "/jobs"],
    ["/password-reset?token=secret", null],
    ["/oauth/kakao?code=secret", null],
  ])("%s에서는 %s", (here, expected) => {
    window.history.replaceState(null, "", here);
    expect(currentNext()).toBe(expected);
  });
});
