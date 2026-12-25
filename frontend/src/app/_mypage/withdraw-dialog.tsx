import { useRouter } from "next/navigation";

import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { useSubmit } from "@/app/(auth)/_lib/use-submit";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { useToast } from "@/components/toast";
import { withdraw } from "@/lib/auth/account";
import { endSession } from "@/lib/auth/token";

/** 탈퇴하기 전에 한 번 더 묻는 창 */
export function WithdrawDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const router = useRouter();
  const toast = useToast();
  const { submit, busy } = useSubmit({
    send: withdraw,
    once: true,
    onSuccess: () => {
      // 서버가 Refresh 쿠키까지 지웠으므로 이 화면의 로그인만 끝내면 된다.
      endSession();
      router.push("/jobs");
      toast("탈퇴했어요");
    },
    onError: (error) => toast(errorMessage(error)),
  });

  return (
    <ConfirmDialog
      open={open}
      onClose={onClose}
      title="정말 탈퇴할까요?"
      description="문서, 지원 내역, 일정이 모두 지워지고 되돌릴 수 없어요."
      confirmLabel="탈퇴"
      onConfirm={() => submit(undefined)}
      pending={busy}
    />
  );
}
