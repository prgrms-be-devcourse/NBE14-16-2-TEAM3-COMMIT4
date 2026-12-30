"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";

import { useLeaveConfirm } from "@/app/_career/use-leave-confirm";
import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { useSubmit } from "@/app/(auth)/_lib/use-submit";
import { Dialog } from "@/components/dialog";
import { BellIcon, BriefcaseIcon, LogoutIcon, PersonIcon, ThemeIcon } from "@/components/icons";
import { useToast } from "@/components/toast";
import { useCloseOnBack } from "@/components/use-close-on-back";
import type { SessionUser } from "@/lib/auth/session";
import { signOut } from "@/lib/auth/token";

import { AccountPane } from "./account-pane";
import { CareerPane } from "./career-pane";
import { DisplayPane } from "./display-pane";
import styles from "./my-page.module.css";
import { NotificationPane } from "./notification-pane";
import { WithdrawDialog } from "./withdraw-dialog";

type Tab = (typeof TABS)[number]["key"];

const TABS = [
  { key: "account", label: "내 계정", Icon: PersonIcon },
  { key: "career", label: "커리어 프로필", Icon: BriefcaseIcon },
  { key: "notifications", label: "알림 설정", Icon: BellIcon },
  { key: "display", label: "화면 설정", Icon: ThemeIcon },
] as const;

/** 마이페이지 창. 위쪽 메뉴의 프로필을 누르면 열린다. */
export function MyPage({
  user,
  open,
  initialTab = "account",
  onClose,
}: {
  user: SessionUser;
  open: boolean;
  initialTab?: Tab;
  onClose: () => void;
}) {
  const [tab, setTab] = useState<Tab>(initialTab);
  const [withdrawing, setWithdrawing] = useState(false);
  const { leave, leaveConfirm, onDirtyChange } = useLeaveConfirm();
  const router = useRouter();
  const toast = useToast();
  const { submit: logout, busy } = useSubmit({
    send: signOut,
    // 공고 화면으로 가면 주소에 둔 검색어와 필터도 함께 지워진다.
    onSuccess: () => router.push("/jobs"),
    onError: (error) => toast(`로그아웃하지 못했어요. ${errorMessage(error)}`),
  });

  function close() {
    setWithdrawing(false);
    onClose();
  }
  useCloseOnBack(open, close);

  return (
    <>
      <Dialog open={open} onClose={() => leave(close)} title="마이페이지" wide>
        <div className={`settings ${styles.layout}`}>
          <nav aria-label="마이페이지">
            <b className="settings-head">마이페이지</b>
            {TABS.map(({ key, label, Icon }) => {
              const on = key === tab;
              return (
                <button
                  key={key}
                  type="button"
                  className={`nav-item ${on ? "is-on" : ""}`}
                  aria-current={on ? "page" : undefined}
                  onClick={() => !on && leave(() => setTab(key))}
                >
                  <Icon />
                  {label}
                </button>
              );
            })}
            <hr />
            <button
              type="button"
              className={`nav-item ${busy ? styles.waiting : ""}`}
              aria-disabled={busy}
              onClick={() => leave(() => logout(undefined))}
            >
              <LogoutIcon />
              로그아웃
            </button>
          </nav>
          {/* 탭을 바꾸면 맨 위부터 보이게 새로 그린다. */}
          <section key={tab} className={`col ${styles.pane}`}>
            {tab === "account" && (
              <AccountPane userId={user.id} onWithdraw={() => setWithdrawing(true)} />
            )}
            {tab === "career" && <CareerPane userId={user.id} onDirtyChange={onDirtyChange} />}
            {tab === "notifications" && <NotificationPane userId={user.id} />}
            {tab === "display" && <DisplayPane />}
          </section>
          <button
            type="button"
            className="icon-btn close-btn"
            aria-label="닫기"
            onClick={() => leave(close)}
          >
            ✕
          </button>
        </div>
      </Dialog>
      {leaveConfirm}
      <WithdrawDialog open={open && withdrawing} onClose={() => setWithdrawing(false)} />
    </>
  );
}
