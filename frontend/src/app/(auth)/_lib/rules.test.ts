import { describe, expect, it } from "vitest";

import { newPasswordProblem, nicknameProblem } from "./rules";

describe("닉네임", () => {
  it.each(["지원", "a", "가나다라마바사아자차카타", "👍🏽", "👨‍👩‍👧"])("%s는 된다", (nickname) => {
    expect(nicknameProblem(nickname)).toBeNull();
  });
  it.each(["", "지 원", "지\u3000원", "\u3164", "\u200B", "가나다라마바사아자차카타파"])(
    "'%s'는 안 된다",
    (nickname) => {
      expect(nicknameProblem(nickname)).not.toBeNull();
    },
  );
});

describe("새 비밀번호", () => {
  it("조건을 모두 채우고 확인과 같으면 된다", () => {
    expect(newPasswordProblem("Abcd123!", "Abcd123!")).toBeNull();
    expect(newPasswordProblem("Abcd123한", "Abcd123한")).toBeNull();
  });
  it.each([
    ["Abc123!", "8자 이상"],
    ["abcd123!", "대문자"],
    ["ABCD123!", "소문자"],
    ["Abcdefg!", "숫자"],
    ["Abcd1234", "특수문자"],
    ["Abcd123 ", "특수문자"],
  ])("%s에는 '%s'가 없다고 알린다", (password, missing) => {
    expect(newPasswordProblem(password, password)).toContain(missing);
  });
  it("너무 길거나 확인과 다르면 알린다", () => {
    const long = `Aa1!${"a".repeat(61)}`;
    const manyBytes = `Aa1!${"가".repeat(23)}`;
    expect(newPasswordProblem(long, long)).toContain("64자");
    expect(newPasswordProblem(manyBytes, manyBytes)).toContain("너무 길어요");
    expect(newPasswordProblem("Abcd123!", "Abcd123?")).toContain("서로 달라요");
  });
});
