import { useSyncExternalStore } from "react";

import { getTheme, onThemeChange, toggleTheme } from "@/lib/theme";

import { SwitchRow } from "./switch-row";

/** 화면 설정. 위쪽 메뉴의 버튼과 같은 값을 바꾼다. */
export function DisplayPane() {
  const theme = useSyncExternalStore(onThemeChange, getTheme, () => "LIGHT");
  return (
    <>
      <h2>화면 설정</h2>
      <div>
        <SwitchRow
          label="밝은 화면"
          description="끄면 어두운 화면으로 봐요"
          on={theme === "LIGHT"}
          onChange={toggleTheme}
        />
      </div>
    </>
  );
}
