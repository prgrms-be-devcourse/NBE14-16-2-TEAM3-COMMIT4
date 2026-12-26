"use client";

import { type FormEvent, useState } from "react";
import { createPortal } from "react-dom";

import { Dialog } from "@/components/dialog";
import { useToast } from "@/components/toast";
import { ApiError } from "@/lib/api/client";

import { sendEmailCode } from "../_lib/api";
import { mailErrorMessage } from "../_lib/error-message";
import { useSubmit } from "../_lib/use-submit";
import styles from "../auth.module.css";
import { SubmitButton } from "./submit-button";

/**
 * 이메일 코드를 보내고 창을 여닫는다. `send(email)`을 부르면 코드를 보낸 뒤 창이 열린다.
 *
 * 방금 보낸 이메일이면 다시 보내지 않고 창만 연다. 창을 닫았다가 닉네임을 고치고 다시 눌러도
 * 받은 코드를 그대로 쓸 수 있다.
 */
export function useEmailCode() {
  const toast = useToast();
  const [email, setEmail] = useState("");
  const [open, setOpen] = useState(false);
  const show = (next: string) => {
    setEmail(next);
    setOpen(true);
  };
  const { submit, busy } = useSubmit({
    send: sendEmailCode,
    onSuccess: (_data, next) => show(next),
    onError: (error, next) => {
      if (error instanceof ApiError && error.code === "TOO_MANY_REQUESTS") {
        // 새로고침하고 다시 누른 경우. 1분 안에 보낸 코드를 아직 쓸 수 있다.
        toast("조금 전에 보낸 코드를 넣어 주세요");
        show(next);
      } else {
        toast(mailErrorMessage(error));
      }
    },
  });
  const send = (next: string) => (next === email ? show(next) : submit(next));

  return { email, open, sending: busy, send, close: () => setOpen(false) };
}

/** 이메일로 보낸 6자리 코드를 받는 창 */
export function EmailCodeDialog({
  email,
  open,
  onClose,
  onSubmit,
  busy,
}: {
  email: string;
  open: boolean;
  onClose: () => void;
  onSubmit: (code: string) => void;
  /** 가입을 기다리는 동안 닫거나 다시 보내지 못하게 한다. */
  busy: boolean;
}) {
  const toast = useToast();
  const resend = useSubmit({
    send: sendEmailCode,
    onSuccess: () => toast("코드를 다시 보냈어요"),
    onError: (error) => toast(mailErrorMessage(error)),
  });
  const waiting = busy || resend.busy;

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const code = String(new FormData(event.currentTarget).get("code")).replace(/\s/g, "");
    if (waiting) return;
    if (!/^\d{6}$/.test(code)) return toast("6자리 숫자를 넣어 주세요");
    onSubmit(code);
  }

  // 코드를 보낸 적이 없으면 띄울 창도 없다.
  if (!email) return null;

  // 공용 CSS가 로그인 화면 틀 안의 카드에서 여백을 없애므로 틀 밖에 둔다.
  return createPortal(
    <Dialog open={open} onClose={onClose} title="이메일 인증" dismissible={!busy}>
      <form className="col" onSubmit={submit}>
        <p className="text-sub">{email}(으)로 보낸 6자리 코드를 넣어 주세요.</p>
        <label className="field">
          인증 코드
          <input
            type="text"
            name="code"
            inputMode="numeric"
            required
            autoComplete="one-time-code"
          />
        </label>
        <p className="note">
          코드는 10분 동안 쓸 수 있어요. 메일이 안 보이면 스팸함도 확인해 주세요.
        </p>
        <div className="row between wrap">
          <button
            type="button"
            className={`btn ${waiting ? styles.waiting : ""}`}
            aria-disabled={waiting}
            onClick={() => !waiting && resend.submit(email)}
          >
            코드 다시 받기
          </button>
          <div className="row">
            <button
              type="button"
              className={`btn ${busy ? styles.waiting : ""}`}
              aria-disabled={busy}
              onClick={() => !busy && onClose()}
            >
              취소
            </button>
            <SubmitButton busy={waiting}>인증하고 가입하기</SubmitButton>
          </div>
        </div>
      </form>
    </Dialog>,
    document.body,
  );
}

/** 코드를 다시 넣으면 되는 에러. 그 밖에는 창을 닫고 양식을 고치게 한다. */
export function canRetryCode(error: unknown) {
  return (
    error instanceof ApiError &&
    ["INVALID_VERIFICATION_CODE", "VERIFICATION_CODE_EXPIRED", "NETWORK_ERROR"].includes(error.code)
  );
}
