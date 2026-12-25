import type { ReactNode } from "react";

import { MainFrame } from "@/components/main-frame";

export default function MainLayout({ children }: { children: ReactNode }) {
  return <MainFrame>{children}</MainFrame>;
}
