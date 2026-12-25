"use client";

import { type FormEvent, useRef, useState } from "react";

import { useToast } from "@/components/toast";
import { startSession } from "@/lib/auth/token";
import { keepThemeForNewAccount } from "@/lib/theme";

import { AuthLink } from "../_components/auth-link";
import { canRetryCode, EmailCodeDialog, useEmailCode } from "../_components/email-code-dialog";
import { LeaveWhenSignedIn } from "../_components/leave-when-signed-in";
import { NewPasswordFields } from "../_components/new-password-fields";
import { NicknameField } from "../_components/nickname-field";
import { SubmitButton } from "../_components/submit-button";
import { agreedToRequired, NO_AGREEMENTS, TermsFields } from "../_components/terms-fields";
import { signup } from "../_lib/api";
import { signupErrorMessage } from "../_lib/error-message";
import { newPasswordProblem, nicknameProblem } from "../_lib/rules";
import { useSubmit } from "../_lib/use-submit";
import styles from "../auth.module.css";

export function SignupForm() {
  const toast = useToast();
  const formRef = useRef<HTMLFormElement>(null);
  const [agreements, setAgreements] = useState(NO_AGREEMENTS);
  const code = useEmailCode();
  const { submit: sendSignup, busy } = useSubmit({
    send: signup,
    once: true,
    onSuccess: (response) => {
      keepThemeForNewAccount();
      startSession(response);
      toast("가입했어요");
    },
    onError: (error) => {
      toast(signupErrorMessage(error));
      if (!canRetryCode(error)) code.close();
    },
  });

  function readForm() {
    const form = new FormData(formRef.current!);
    const text = (name: string) => String(form.get(name));
    return {
      email: text("email"),
      nickname: text("nickname"),
      password: text("password"),
      passwordConfirm: text("passwordConfirm"),
    };
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    const { email, nickname, password, passwordConfirm } = readForm();
    const problem = nicknameProblem(nickname) ?? newPasswordProblem(password, passwordConfirm);
    if (problem) return toast(problem);
    code.send(email);
  }

  return (
    <>
      <LeaveWhenSignedIn />
      <h1>회원가입</h1>
      <p className={`text-sub ${styles.lead}`}>이메일은 로그인할 때 써요.</p>
      <form ref={formRef} className="col" onSubmit={submit}>
        <label className="field">
          이메일
          <input type="email" name="email" required maxLength={255} autoComplete="username" />
        </label>
        <NicknameField />
        <NewPasswordFields label="비밀번호" />
        <TermsFields value={agreements} onChange={setAgreements} />
        <SubmitButton busy={code.sending} disabled={!agreedToRequired(agreements)}>
          이메일 인증하고 가입하기
        </SubmitButton>
        <p className="hint">필수 약관에 동의하면 가입할 수 있어요.</p>
      </form>
      <p className={`text-sub ${styles.after}`}>
        이미 계정이 있나요?{" "}
        <AuthLink href="/login">
          <b className="fg-text">로그인</b>
        </AuthLink>
      </p>
      <EmailCodeDialog
        email={code.email}
        open={code.open}
        onClose={code.close}
        busy={busy}
        onSubmit={(emailCode) =>
          // 코드를 보내는 사이에 이메일 칸을 고쳤을 수 있다. 코드를 받은 이메일로 가입한다.
          sendSignup({ ...readForm(), email: code.email, emailCode, agreements })
        }
      />
    </>
  );
}
