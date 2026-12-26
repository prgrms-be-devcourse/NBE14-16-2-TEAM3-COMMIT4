const STORAGE_KEY = "theme";

/** 밝은 화면, 어두운 화면. 서버의 값(명세 1-10)과 같은 이름을 쓴다. */
export type Theme = "LIGHT" | "DARK";

/**
 * 고른 화면(밝은/어두운)을 화면이 그려지기 전에 `<html data-theme>`에 넣는 코드.
 *
 * React가 켜진 뒤에 넣으면 밝은 화면이 잠깐 보였다가 바뀐다. 그래서 layout의 `<head>`에 직접 넣는다.
 */
export const THEME_SCRIPT = `try{if(localStorage.getItem("${STORAGE_KEY}")==="dark")document.documentElement.dataset.theme="dark"}catch{}`;

const shown = new Set<() => void>();
const chosen = new Set<() => void>();

function listen(listeners: Set<() => void>, listener: () => void) {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}

/** 보이는 화면이 바뀌면 알려 준다. */
export const onThemeChange = (listener: () => void) => listen(shown, listener);

/** 사람이 직접 골랐을 때만 알려 준다. 계정에 저장하는 `ThemeKeeper`가 쓴다. */
export const onThemeChosen = (listener: () => void) => listen(chosen, listener);

export function getTheme(): Theme {
  return document.documentElement.dataset.theme === "dark" ? "DARK" : "LIGHT";
}

/** 화면을 바꾸고, 다음에 들어와도 그대로이도록 이 브라우저에 적어 둔다. */
export function applyTheme(theme: Theme) {
  const value = theme === "DARK" ? "dark" : "light";
  document.documentElement.dataset.theme = value;
  try {
    localStorage.setItem(STORAGE_KEY, value);
  } catch {
    // 저장소를 막아 둔 브라우저에서는 이번 화면에서만 바뀐다.
  }
  shown.forEach((listener) => listener());
}

/** 밝은 화면과 어두운 화면을 바꾼다. 로그인했으면 계정에도 저장된다. */
export function toggleTheme() {
  applyTheme(getTheme() === "DARK" ? "LIGHT" : "DARK");
  chosen.forEach((listener) => listener());
}

/** 가입하기 전에 고른 화면을 새 계정에 옮긴다. 로그인한 상태로 바꾸기 전에 부른다. */
export function keepThemeForNewAccount() {
  if (getTheme() === "DARK") chosen.forEach((listener) => listener());
}
