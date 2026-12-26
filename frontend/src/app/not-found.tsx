import Link from "next/link";

import { EmptyState } from "@/components/empty-state";
import { MainFrame } from "@/components/main-frame";

export default function NotFound() {
  return (
    <MainFrame>
      <div className="card">
        <EmptyState title="없는 화면이에요" description="주소가 맞는지 확인해 주세요.">
          <Link href="/" className="btn sm primary">
            홈으로
          </Link>
        </EmptyState>
      </div>
    </MainFrame>
  );
}
