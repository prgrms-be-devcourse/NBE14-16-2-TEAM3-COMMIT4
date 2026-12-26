import { useQuery, useQueryClient } from "@tanstack/react-query";
import { type FormEvent, useState } from "react";

import { useOnboarding } from "@/app/_onboarding/onboarding";
import { NewPasswordFields } from "@/app/(auth)/_components/new-password-fields";
import { NicknameField } from "@/app/(auth)/_components/nickname-field";
import { SubmitButton } from "@/app/(auth)/_components/submit-button";
import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { newPasswordProblem, nicknameProblem } from "@/app/(auth)/_lib/rules";
import { useSubmit } from "@/app/(auth)/_lib/use-submit";
import { useToast } from "@/components/toast";
import { isTimeout } from "@/lib/api/request";
import { accountQuery, changePassword, type MyAccount, updateAccount } from "@/lib/auth/account";
import { useSession } from "@/lib/auth/session";

import styles from "./my-page.module.css";
import { PaneState } from "./pane-state";

const PROVIDER_NAMES = { KAKAO: "카카오", NAVER: "네이버", GOOGLE: "구글" };

/** 내 계정: 닉네임, 휴대폰, 비밀번호, 탈퇴 */
export function AccountPane({ userId, onWithdraw }: { userId: number; onWithdraw: () => void }) {
  const { data: account, error, refetch } = useQuery(accountQuery(userId));

  return (
    <>
      <h2>내 계정</h2>
      {account ? (
        <>
          <Profile account={account} />
          <NicknameForm account={account} />
          <Phone account={account} />
          {account.hasPassword && <PasswordForm />}
          <div className="row between divider-top">
            <div>
              <b>회원 탈퇴</b>
              <div className="text-sub">문서, 지원 내역, 일정이 모두 지워져요</div>
            </div>
            <button type="button" className="btn danger sm" onClick={onWithdraw}>
              탈퇴
            </button>
          </div>
        </>
      ) : (
        <PaneState error={error} onRetry={refetch} />
      )}
    </>
  );
}

function Profile({ account }: { account: MyAccount }) {
  const { nickname, email, emailVerified, socialProvider } = account;
  return (
    <div className={`row ${styles.profile}`}>
      <span className={`avatar ${styles.avatar}`} aria-hidden="true">
        {Array.from(nickname)[0]}
      </span>
      <div>
        <h3>{nickname}</h3>
        <div className="text-sub">
          {socialProvider ? (
            `${PROVIDER_NAMES[socialProvider]} 계정으로 로그인`
          ) : (
            <>
              {email} {emailVerified && <span className="tag is-match">이메일 인증됨</span>}
            </>
          )}
        </div>
      </div>
    </div>
  );
}

function NicknameForm({ account }: { account: MyAccount }) {
  const queryClient = useQueryClient();
  const { updateUser } = useSession();
  const toast = useToast();
  // 고친 글자만 따로 둔다. 저장이 끝나기 전에 창을 닫았다 열어도 칸에 옛 닉네임이 남지 않는다.
  const [draft, setDraft] = useState<string | null>(null);
  const { submit, busy } = useSubmit({
    send: (nickname: string) => updateAccount({ nickname }),
    onSuccess: async (saved) => {
      const { queryKey } = accountQuery(account.id);
      // 먼저 떠난 조회가 늦게 와서 옛 닉네임으로 덮지 않게 한다.
      await queryClient.cancelQueries({ queryKey });
      queryClient.setQueryData(queryKey, saved);
      updateUser(saved);
      // 기다리는 사이에 더 고쳤으면 그대로 둔다.
      setDraft((current) => (current === saved.nickname ? null : current));
      toast("닉네임을 저장했어요");
    },
    onError: (error) => toast(errorMessage(error)),
  });

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const nickname = String(new FormData(event.currentTarget).get("nickname"));
    const problem = nicknameProblem(nickname);
    if (problem) return toast(problem);
    submit(nickname);
  }

  return (
    <form className="col" onSubmit={save}>
      <NicknameField
        value={draft ?? account.nickname}
        onChange={(event) => setDraft(event.target.value)}
      />
      <div className={styles.start}>
        <SubmitButton busy={busy}>저장</SubmitButton>
      </div>
    </form>
  );
}

function Phone({ account }: { account: MyAccount }) {
  const { start, changePhone } = useOnboarding();
  const verified = account.phoneVerified && account.phoneNumber;
  return (
    <div className="row between wrap divider-top">
      <div>
        <b>휴대폰 번호</b>
        <div className="text-sub">
          {verified ? (
            <>
              {account.phoneNumber} <span className="tag is-match">휴대폰 인증됨</span>
            </>
          ) : (
            "아직 인증하지 않았어요. 커리어 정보를 넣으려면 인증이 필요해요."
          )}
        </div>
      </div>
      <button type="button" className="btn sm" onClick={verified ? changePhone : start}>
        {verified ? "번호 바꾸기" : "인증하기"}
      </button>
    </div>
  );
}

function PasswordForm() {
  const toast = useToast();
  // 바꾸고 나면 양식을 새로 그려 칸을 비운다.
  const [changed, setChanged] = useState(0);
  const { submit, busy } = useSubmit({
    send: changePassword,
    onSuccess: () => {
      setChanged((count) => count + 1);
      toast("비밀번호를 바꿨어요. 다른 기기에서는 다시 로그인해야 해요.");
    },
    onError: (error) =>
      toast(
        isTimeout(error)
          ? "서버가 답하지 않아요. 비밀번호가 바뀌었을 수 있어요. 새 비밀번호로 로그인해 확인해 주세요."
          : errorMessage(error),
      ),
  });

  function change(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const newPassword = String(form.get("password"));
    const newPasswordConfirm = String(form.get("passwordConfirm"));
    const problem = newPasswordProblem(newPassword, newPasswordConfirm);
    if (problem) return toast(problem);
    submit({
      currentPassword: String(form.get("currentPassword")),
      newPassword,
      newPasswordConfirm,
    });
  }

  return (
    <form key={changed} className="col divider-top" onSubmit={change}>
      <h3>비밀번호 변경</h3>
      <label className="field">
        현재 비밀번호
        <input type="password" name="currentPassword" required autoComplete="current-password" />
      </label>
      <NewPasswordFields label="새 비밀번호" />
      <div className={styles.start}>
        <SubmitButton busy={busy} primary={false}>
          변경
        </SubmitButton>
      </div>
    </form>
  );
}
