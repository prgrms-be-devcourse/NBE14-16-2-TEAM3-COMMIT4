import type { ComponentProps } from "react";

import { NICKNAME_MAX_LENGTH } from "../_lib/rules";

/** 닉네임 칸. 이름은 `nickname`. */
export function NicknameField(input: ComponentProps<"input">) {
  return (
    <label className="field">
      닉네임 <small>공백 없이 {NICKNAME_MAX_LENGTH}자까지</small>
      <input
        type="text"
        name="nickname"
        required
        maxLength={NICKNAME_MAX_LENGTH}
        autoComplete="nickname"
        {...input}
      />
    </label>
  );
}
