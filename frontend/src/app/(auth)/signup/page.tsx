import type { Metadata } from "next";

import { Fresh } from "../_components/fresh";
import { SignupForm } from "./signup-form";

export const metadata: Metadata = { title: "회원가입 | 최최종" };

export default function SignupPage() {
  return (
    <Fresh>
      <SignupForm />
    </Fresh>
  );
}
