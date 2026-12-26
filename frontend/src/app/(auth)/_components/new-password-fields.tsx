"use client";

import { useState } from "react";

import { PASSWORD_RULES } from "../_lib/rules";

/** 새 비밀번호와 확인. 넣는 동안 채운 조건과 못 채운 조건을 보여 준다. 이름은 `password`, `passwordConfirm`. */
export function NewPasswordFields({ label }: { label: string }) {
  const [password, setPassword] = useState("");
  const [confirm, setConfirm] = useState("");

  return (
    <>
      <label className="field">
        {label}
        <input
          type="password"
          name="password"
          required
          autoComplete="new-password"
          value={password}
          onChange={(event) => setPassword(event.target.value)}
        />
        <ul className="pw-rules" aria-live="polite">
          {PASSWORD_RULES.map(({ label: rule, test }) => (
            <li key={rule} className={test(password) ? "is-ok" : undefined}>
              {rule}
            </li>
          ))}
        </ul>
      </label>
      <label className="field">
        {label} 확인
        <input
          type="password"
          name="passwordConfirm"
          required
          autoComplete="new-password"
          value={confirm}
          onChange={(event) => setConfirm(event.target.value)}
        />
        <span className="hint" aria-live="polite">
          {confirm && (confirm === password ? "비밀번호가 같아요" : "비밀번호가 서로 달라요")}
        </span>
      </label>
    </>
  );
}
