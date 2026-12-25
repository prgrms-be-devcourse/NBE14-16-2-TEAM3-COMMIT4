"use client";

import { useRouter, useSearchParams } from "next/navigation";
import type { FormEvent } from "react";

import { useToast } from "@/components/toast";
import { ApiError } from "@/lib/api/client";
import { isTimeout } from "@/lib/api/request";
import { endSession } from "@/lib/auth/token";

import { AuthLink } from "../_components/auth-link";
import { NewPasswordFields } from "../_components/new-password-fields";
import { SubmitButton } from "../_components/submit-button";
import { requestPasswordReset, resetPassword } from "../_lib/api";
import { errorMessage, mailErrorMessage } from "../_lib/error-message";
import { newPasswordProblem } from "../_lib/rules";
import { useSubmit } from "../_lib/use-submit";
import styles from "../auth.module.css";

/** 메일의 링크(`?token=`)로 들어오면 새 비밀번호를 정하고, 아니면 링크를 보낸다. */
export function PasswordReset() {
  const token = useSearchParams().get("token");
  return token ? <NewPasswordForm key={token} token={token} /> : <RequestForm />;
}

function RequestForm() {
  const toast = useToast();
  const {
    submit: sendRequest,
    busy,
    isSuccess,
    variables,
  } = useSubmit({
    send: requestPasswordReset,
    onSuccess: () => toast("재설정 링크를 보냈어요"),
    onError: (error) => toast(mailErrorMessage(error)),
  });

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    sendRequest(String(new FormData(event.currentTarget).get("email")));
  }

  return (
    <>
      <h1>비밀번호 찾기</h1>
      <p className={`text-sub ${styles.lead}`}>가입한 이메일로 재설정 링크를 보내요.</p>
      <form className="col" onSubmit={submit}>
        <label className="field">
          가입한 이메일
          <input type="email" name="email" required autoComplete="username" />
        </label>
        <SubmitButton busy={busy}>
          {isSuccess ? "재설정 링크 다시 보내기" : "재설정 링크 보내기"}
        </SubmitButton>
        {isSuccess && (
          <p className="note">
            {variables}(으)로 재설정 링크를 보냈어요. 링크는 30분 동안 쓸 수 있어요. 메일이 안
            보이면 스팸함도 확인해 주세요.
          </p>
        )}
      </form>
      <BackToLogin />
    </>
  );
}

function NewPasswordForm({ token }: { token: string }) {
  const toast = useToast();
  const router = useRouter();
  const { submit: sendPassword, busy } = useSubmit({
    send: resetPassword,
    once: true,
    onSuccess: () => {
      // 서버가 모든 기기의 로그인을 끊었다. 이 화면도 맞춘다.
      endSession();
      toast("비밀번호를 바꿨어요. 새 비밀번호로 로그인해 주세요.");
    },
    onError: (error) =>
      toast(
        isTimeout(error)
          ? "서버가 답하지 않아요. 비밀번호가 바뀌었을 수 있어요. 새 비밀번호로 로그인해 확인해 주세요."
          : errorMessage(error),
      ),
    move: {
      onSuccess: () => router.replace("/login"),
      onError: (error) => {
        if (error instanceof ApiError && error.code === "INVALID_RESET_TOKEN") {
          router.replace("/password-reset");
        }
      },
    },
  });

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const newPassword = String(form.get("password"));
    const newPasswordConfirm = String(form.get("passwordConfirm"));
    const problem = newPasswordProblem(newPassword, newPasswordConfirm);
    if (problem) return toast(problem);
    sendPassword({ token, newPassword, newPasswordConfirm });
  }

  return (
    <>
      <h1>비밀번호 다시 정하기</h1>
      <p className={`text-sub ${styles.lead}`}>바꾸면 모든 기기에서 로그아웃돼요.</p>
      <form className="col" onSubmit={submit}>
        <NewPasswordFields label="새 비밀번호" />
        <SubmitButton busy={busy}>비밀번호 바꾸기</SubmitButton>
      </form>
      <BackToLogin />
    </>
  );
}

function BackToLogin() {
  return (
    <p className={`text-sub ${styles.after}`}>
      <AuthLink href="/login">← 로그인으로</AuthLink>
    </p>
  );
}
