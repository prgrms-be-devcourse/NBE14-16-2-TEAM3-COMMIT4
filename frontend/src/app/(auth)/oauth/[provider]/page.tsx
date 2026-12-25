import type { Metadata } from "next";
import { Suspense } from "react";

import { Fresh } from "../../_components/fresh";
import { SocialCallback } from "./social-callback";

export const metadata: Metadata = {
  title: "로그인 | 최최종",
  // 주소에 인가 코드가 있으므로 다른 사이트에 넘기지 않는다.
  referrer: "no-referrer",
};

/** 소셜 로그인 창에서 돌아오는 주소. 각 개발자 사이트에 등록한 주소와 같아야 한다. */
export default function SocialCallbackPage() {
  return (
    <Suspense>
      <Fresh>
        <SocialCallback />
      </Fresh>
    </Suspense>
  );
}
