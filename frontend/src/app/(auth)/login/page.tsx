import type { Metadata } from "next";

import { Fresh } from "../_components/fresh";
import { LoginForm } from "./login-form";

export const metadata: Metadata = { title: "로그인 | 최최종" };

export default function LoginPage() {
  return (
    <Fresh>
      <LoginForm />
    </Fresh>
  );
}
