import { ConfirmDialog } from "@/components/confirm-dialog";
import { useCloseOnBack } from "@/components/use-close-on-back";

import { APPLICATION_STATUSES } from "../../jobs/_lib/format";
import styles from "./applications.module.css";
import type { StatusChange } from "./use-status-change";

/** 준비 중에서 벗어나기 전에 문서가 잠긴다고 묻는 창 */
export function StatusConfirm({ statusChange }: { statusChange: StatusChange }) {
  const { asking } = statusChange;
  useCloseOnBack(asking !== null, statusChange.cancel);

  return (
    <ConfirmDialog
      open={asking !== null}
      onClose={statusChange.cancel}
      title={
        asking
          ? `'${asking.application.posting.companyName}' 지원을 '${APPLICATION_STATUSES[asking.to].name}'(으)로 바꿀까요?`
          : ""
      }
      description={
        <>
          {asking?.noDocuments && (
            <strong className={styles.warning}>붙인 문서가 없어요. 그래도 바꿀까요?</strong>
          )}
          바꾸면 붙인 문서를 고칠 수 없어요. &apos;준비 중&apos;으로 되돌리면 다시 고칠 수 있어요.
        </>
      }
      confirmLabel="바꾸기"
      tone="primary"
      onConfirm={statusChange.confirm}
    />
  );
}
