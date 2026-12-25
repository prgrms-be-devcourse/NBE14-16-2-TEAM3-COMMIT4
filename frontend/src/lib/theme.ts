const STORAGE_KEY = "theme";

/**
 * 고른 화면(밝은/어두운)을 화면이 그려지기 전에 `<html data-theme>`에 넣는 코드.
 *
 * React가 켜진 뒤에 넣으면 밝은 화면이 잠깐 보였다가 바뀐다. 그래서 layout의 `<head>`에 직접 넣는다.
 */
export const THEME_SCRIPT = `try{if(localStorage.getItem("${STORAGE_KEY}")==="dark")document.documentElement.dataset.theme="dark"}catch{}`;

/** 밝은 화면과 어두운 화면을 바꾸고, 다음에 들어와도 그대로이도록 저장한다. */
export function toggleTheme() {
  const root = document.documentElement;
  const next = root.dataset.theme === "dark" ? "light" : "dark";
  root.dataset.theme = next;
  try {
    localStorage.setItem(STORAGE_KEY, next);
  } catch {
    // 저장소를 막아 둔 브라우저에서는 이번 화면에서만 바뀐다.
  }
}
