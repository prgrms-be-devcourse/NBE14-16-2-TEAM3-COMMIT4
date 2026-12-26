"use client";

import Link from "next/link";
import type { FormEvent } from "react";

import { useToast } from "@/components/toast";
import { startSession } from "@/lib/auth/token";

import { AuthLink } from "../_components/auth-link";
import { LeaveWhenSignedIn } from "../_components/leave-when-signed-in";
import { SubmitButton } from "../_components/submit-button";
import { login } from "../_lib/api";
import { errorMessage } from "../_lib/error-message";
import { beginSocialLogin, type Provider, PROVIDERS } from "../_lib/social";
import { useSubmit } from "../_lib/use-submit";
import styles from "../auth.module.css";

export function LoginForm() {
  const toast = useToast();
  const { submit: sendLogin, busy } = useSubmit({
    send: login,
    once: true,
    onSuccess: startSession,
    onError: (error) => toast(errorMessage(error)),
  });

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    sendLogin({ email: String(form.get("email")), password: String(form.get("password")) });
  }

  function loginWith(provider: Provider) {
    try {
      const url = beginSocialLogin(provider);
      if (!url) return toast(`${PROVIDERS[provider].name} 로그인은 아직 쓸 수 없어요`);
      window.location.assign(url);
    } catch (error) {
      toast(errorMessage(error));
    }
  }

  return (
    <>
      <LeaveWhenSignedIn />
      <h1>로그인</h1>
      <p className={`text-sub ${styles.lead}`}>이메일이나 소셜 계정으로 로그인해요.</p>
      <form className="col" onSubmit={submit}>
        <label className="field">
          이메일
          <input type="email" name="email" required autoComplete="username" />
        </label>
        <label className="field">
          비밀번호
          <input type="password" name="password" required autoComplete="current-password" />
        </label>
        <SubmitButton busy={busy}>로그인</SubmitButton>
      </form>
      <div className={`row between ${styles.links}`}>
        <AuthLink href="/password-reset">
          <span className="text-sub">비밀번호를 잊었어요</span>
        </AuthLink>
        <AuthLink href="/signup">
          <b>회원가입</b>
        </AuthLink>
      </div>
      <div className="col divider-top">
        <div className="row">
          {(Object.keys(PROVIDERS) as Provider[]).map((provider) => (
            <button
              key={provider}
              type="button"
              className="btn grow"
              aria-label={`${PROVIDERS[provider].name}로 로그인`}
              onClick={() => loginWith(provider)}
            >
              {PROVIDERS[provider].name}
            </button>
          ))}
        </div>
        <Link href="/jobs" className={`text-sub ${styles.browse}`}>
          로그인 없이 둘러보기 →
        </Link>
      </div>
    </>
  );
}
