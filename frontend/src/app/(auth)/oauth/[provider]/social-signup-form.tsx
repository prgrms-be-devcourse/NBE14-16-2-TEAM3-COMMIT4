"use client";

import { useRouter } from "next/navigation";
import { type FormEvent, useRef, useState } from "react";

import { useToast } from "@/components/toast";
import { ApiError } from "@/lib/api/client";
import { startSession } from "@/lib/auth/token";
import { keepThemeForNewAccount } from "@/lib/theme";

import { canRetryCode, EmailCodeDialog, useEmailCode } from "../../_components/email-code-dialog";
import { LeaveWhenSignedIn } from "../../_components/leave-when-signed-in";
import { NicknameField } from "../../_components/nickname-field";
import { SubmitButton } from "../../_components/submit-button";
import { agreedToRequired, NO_AGREEMENTS, TermsFields } from "../../_components/terms-fields";
import { socialSignup, type SocialSignupRequired } from "../../_lib/api";
import { signupErrorMessage } from "../../_lib/error-message";
import { nicknameProblem } from "../../_lib/rules";
import { type Provider, PROVIDERS } from "../../_lib/social";
import { useSubmit } from "../../_lib/use-submit";
import styles from "../../auth.module.css";

/** 처음 온 소셜 사용자의 가입 마치기. 네이버처럼 이메일이 인증되지 않았으면 코드도 받는다. */
export function SocialSignupForm({
  provider,
  signup,
  next,
}: {
  provider: Provider;
  signup: SocialSignupRequired;
  next: string | null;
}) {
  const toast = useToast();
  const router = useRouter();
  const formRef = useRef<HTMLFormElement>(null);
  const [agreements, setAgreements] = useState(NO_AGREEMENTS);
  const code = useEmailCode();
  const { submit: sendSignup, busy } = useSubmit({
    send: socialSignup,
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
    move: {
      onError: (error) => {
        if (error instanceof ApiError && error.code === "INVALID_SIGNUP_TOKEN") {
          // 가입 토큰은 10분만 쓸 수 있다. 소셜 로그인부터 다시 해야 한다.
          router.replace(next ? `/login?next=${encodeURIComponent(next)}` : "/login");
        }
      },
    },
  });
  const { signupToken, email, emailVerificationRequired } = signup;

  const readNickname = () => String(new FormData(formRef.current!).get("nickname"));

  function submit(event: FormEvent) {
    event.preventDefault();
    const nickname = readNickname();
    const problem = nicknameProblem(nickname);
    if (problem) return toast(problem);
    if (emailVerificationRequired) code.send(email);
    else sendSignup({ signupToken, nickname, agreements });
  }

  return (
    <>
      <LeaveWhenSignedIn next={next} />
      <h1>{PROVIDERS[provider].name} 계정으로 시작하기</h1>
      <p className={`text-sub ${styles.lead}`}>
        처음이에요. 약관에 동의하고 닉네임만 정하면 가입이 끝나요.
      </p>
      <form ref={formRef} className="col" onSubmit={submit}>
        <label className="field">
          이메일
          <input type="email" value={email} readOnly />
        </label>
        <NicknameField defaultValue={signup.suggestedNickname ?? undefined} />
        <TermsFields value={agreements} onChange={setAgreements} />
        <SubmitButton busy={busy || code.sending} disabled={!agreedToRequired(agreements)}>
          {emailVerificationRequired ? "이메일 인증하고 가입하기" : "가입하기"}
        </SubmitButton>
        <p className="hint">필수 약관에 동의하면 가입할 수 있어요.</p>
      </form>
      <EmailCodeDialog
        email={code.email}
        open={code.open}
        onClose={code.close}
        busy={busy}
        onSubmit={(emailCode) =>
          sendSignup({ signupToken, emailCode, nickname: readNickname(), agreements })
        }
      />
    </>
  );
}
