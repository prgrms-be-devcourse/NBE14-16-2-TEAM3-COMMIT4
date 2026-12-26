// 서버의 검사(명세 1-2)와 같은 규칙. 이메일 코드를 보내기 전에 알려 주려고 화면에서도 본다.

export const NICKNAME_MAX_LENGTH = 12;

/** 눈에 보이는 글자 하나. 공백, 서식 문자, 결합 문자, 한글 채움 문자, 점자 빈칸이 아니다. */
const VISIBLE = "[^\\s\\p{Cf}\\p{M}\\u115F\\u1160\\u3164\\uFFA0\\u2800]";
const NICKNAME = new RegExp(`^${VISIBLE}(?:\\p{M}|\\u200D?${VISIBLE})*$`, "u");

export const PASSWORD_RULES: { label: string; test: (password: string) => boolean }[] = [
  { label: "8자 이상", test: (password) => [...password].length >= 8 },
  { label: "대문자", test: (password) => /[A-Z]/.test(password) },
  { label: "소문자", test: (password) => /[a-z]/.test(password) },
  { label: "숫자", test: (password) => /[0-9]/.test(password) },
  { label: "특수문자", test: (password) => /[^A-Za-z0-9 \t\n\v\f\r]/.test(password) },
];

const PASSWORD_MAX_LENGTH = 64;
/** 서버가 비밀번호를 저장할 때의 한도. 한글은 한 글자가 3바이트다. */
const PASSWORD_MAX_BYTES = 72;

/** 틀린 곳이 있으면 알릴 글, 없으면 null */
export function nicknameProblem(nickname: string): string | null {
  return nickname.length <= NICKNAME_MAX_LENGTH && NICKNAME.test(nickname)
    ? null
    : `닉네임은 공백 없이 ${NICKNAME_MAX_LENGTH}자까지 쓸 수 있어요`;
}

/** 틀린 곳이 있으면 알릴 글, 없으면 null */
export function newPasswordProblem(password: string, confirm: string): string | null {
  const missing = PASSWORD_RULES.filter(({ test }) => !test(password)).map(({ label }) => label);
  if (missing.length > 0) return `비밀번호 조건을 확인해 주세요: ${missing.join(", ")}`;
  if (password.length > PASSWORD_MAX_LENGTH) {
    return `비밀번호는 ${PASSWORD_MAX_LENGTH}자까지 쓸 수 있어요`;
  }
  if (new TextEncoder().encode(password).length > PASSWORD_MAX_BYTES) {
    return "비밀번호가 너무 길어요. 한글은 24자까지 쓸 수 있어요";
  }
  return password === confirm ? null : "비밀번호가 서로 달라요";
}
