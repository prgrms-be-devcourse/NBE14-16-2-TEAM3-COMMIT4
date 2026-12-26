import type { FormEvent } from "react";

import { SubmitButton } from "@/app/(auth)/_components/submit-button";
import { useToast } from "@/components/toast";

import { focusOnMount } from "./focus-on-mount";
import styles from "./onboarding.module.css";
import { formatPhoneNumber, toPhoneNumber } from "./phone-number";
import { TimeLeft } from "./time-left";
import type { usePhoneVerification } from "./use-phone-verification";

/** 휴대폰 번호를 넣고, 문자로 받은 코드를 넣는 양식 */
export function PhoneStep({
  verification: { typed, setTyped, sent, sentCount, busy, requestCode, resend, verify },
  askCode,
  description,
  descriptionId,
  closeLabel,
  onClose,
}: {
  verification: ReturnType<typeof usePhoneVerification>;
  /** 코드를 넣을 차례인지 */
  askCode: boolean;
  description: string;
  descriptionId: string;
  closeLabel: string;
  onClose: () => void;
}) {
  const toast = useToast();
  const waiting = busy ? styles.waiting : "";
  const code = askCode ? sent : null;

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    if (code) {
      const value = String(new FormData(event.currentTarget).get("code")).replace(/\s/g, "");
      if (!/^\d{6}$/.test(value)) return toast("6자리 숫자를 넣어 주세요");
      return verify(value);
    }
    const phoneNumber = toPhoneNumber(typed);
    if (!phoneNumber) return toast("010-0000-0000처럼 넣어 주세요");
    requestCode(phoneNumber);
  }

  return (
    <form className="col" onSubmit={submit}>
      <p id={descriptionId} className="text-sub">
        {description}
      </p>
      <label className="field">
        휴대폰 번호
        <input
          ref={focusOnMount}
          type="tel"
          name="phone"
          required
          autoComplete="tel-national"
          placeholder="010-0000-0000"
          value={code ? formatPhoneNumber(code.phoneNumber) : typed}
          readOnly={busy || !!code}
          onChange={(event) => setTyped(event.target.value)}
        />
      </label>
      {code && (
        <>
          <label className="field">
            인증 코드
            <small>
              6자리
              {/* 칸의 이름이 매초 바뀌어 화면 낭독기가 거듭 읽지 않게 숨긴다. 아래 글에 3분이라고 적었다. */}
              {code.expiresAt !== null && (
                <span aria-hidden="true">
                  {" · "}
                  <TimeLeft key={code.expiresAt} expiresAt={code.expiresAt} />
                </span>
              )}
            </small>
            <input
              key={sentCount}
              ref={focusOnMount}
              type="text"
              name="code"
              inputMode="numeric"
              required
              autoComplete="one-time-code"
            />
          </label>
          <p className="note">
            코드는 3분 동안 쓸 수 있어요. 번호를 잘못 넣었으면 창을 닫았다가 다시 열어 주세요.
          </p>
        </>
      )}
      <div className="row between wrap">
        <span>
          {code && (
            <button
              type="button"
              className={`btn ${waiting}`}
              aria-disabled={busy}
              onClick={() => !busy && resend()}
            >
              코드 다시 받기
            </button>
          )}
        </span>
        <div className="row">
          <button type="button" className="btn" onClick={onClose}>
            {closeLabel}
          </button>
          <SubmitButton busy={busy}>{code ? "인증하기" : "인증 코드 받기"}</SubmitButton>
        </div>
      </div>
    </form>
  );
}
