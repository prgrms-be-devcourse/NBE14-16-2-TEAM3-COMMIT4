"use client";

import Link from "next/link";
import { useParams, useSearchParams } from "next/navigation";
import { useEffect, useState } from "react";

import { LeaveWhenSignedIn } from "../../_components/leave-when-signed-in";
import { errorMessage } from "../../_lib/error-message";
import { finishSocialLogin, isProvider, PROVIDERS, type SocialResult } from "../../_lib/social";
import styles from "../../auth.module.css";
import { SocialSignupForm } from "./social-signup-form";

export function SocialCallback() {
  const { provider } = useParams<{ provider: string }>();
  const query = useSearchParams().toString();
  const [result, setResult] = useState<SocialResult | null>(null);

  useEffect(() => {
    if (!isProvider(provider)) return;
    let here = true;
    void finishSocialLogin(provider, query).then((next) => here && setResult(next));
    return () => {
      here = false;
    };
  }, [provider, query]);

  if (!isProvider(provider)) {
    return <Failed message="지원하지 않는 로그인이에요." next={null} />;
  }
  if (result?.type === "cancelled") {
    return <Failed message="로그인을 취소했어요." next={result.next} />;
  }
  if (result?.type === "failed") {
    return <Failed message={errorMessage(result.error)} next={result.next} />;
  }
  if (result?.type === "signup") {
    return <SocialSignupForm provider={provider} signup={result.signup} next={result.next} />;
  }
  return (
    <div className="empty" role="status">
      {result && <LeaveWhenSignedIn next={result.next} />}
      <div className="spinner" />
      <b>{PROVIDERS[provider].name} 계정으로 로그인하고 있어요</b>
    </div>
  );
}

function Failed({ message, next }: { message: string; next: string | null }) {
  return (
    <>
      <h1>로그인하지 못했어요</h1>
      <p className={`text-sub ${styles.lead}`} role="alert">
        {message}
      </p>
      <Link
        href={next ? `/login?next=${encodeURIComponent(next)}` : "/login"}
        className="btn primary"
      >
        로그인 화면으로
      </Link>
    </>
  );
}
