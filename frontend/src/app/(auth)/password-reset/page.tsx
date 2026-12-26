import type { Metadata } from "next";
import { Suspense } from "react";

import { Fresh } from "../_components/fresh";
import { PasswordReset } from "./password-reset";

export const metadata: Metadata = {
  title: "비밀번호 찾기 | 최최종",
  // 주소에 재설정 토큰이 있으므로 다른 사이트에 넘기지 않는다.
  referrer: "no-referrer",
};

export default function PasswordResetPage() {
  return (
    <Suspense>
      <Fresh>
        <PasswordReset />
      </Fresh>
    </Suspense>
  );
}
