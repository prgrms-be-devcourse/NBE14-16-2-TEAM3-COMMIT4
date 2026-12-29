import { useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useState } from "react";

import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { useSubmit } from "@/app/(auth)/_lib/use-submit";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { useToast } from "@/components/toast";
import { useCloseOnBack } from "@/components/use-close-on-back";
import { ApiError } from "@/lib/api/client";
import { getAccessToken, isSessionChanged, requireSameUser } from "@/lib/auth/token";

import {
  type ApplicationDetail,
  deleteApplication,
  type DeletePreview,
  fetchDeletePreview,
} from "../_lib/api";

/** 함께 지워지는 것을 있는 것만 적는다. 진행 기록은 담을 때부터 한 줄이 있다. */
function lostWith(preview: DeletePreview) {
  const lost = [
    ["진행 기록", preview.historyCount],
    ["일정", preview.scheduleCount],
    ["붙인 문서", preview.attachedDocumentCount],
    ["이 공고에서 고친 버전", preview.applicationVersionCount],
    ["분석 결과", preview.analysisCount],
  ] as const;
  return lost
    .filter(([, count]) => count > 0)
    .map(([name, count]) => `${name} ${count}개`)
    .join(", ");
}

/** 지원 삭제. 함께 지워지는 개수를 받아 온 뒤에 묻는다. */
export function DeleteCard({
  application,
  userId,
}: {
  application: ApplicationDetail;
  userId: number;
}) {
  const client = useQueryClient();
  const router = useRouter();
  const toast = useToast();
  const [preview, setPreview] = useState<DeletePreview | null>(null);
  const close = () => setPreview(null);

  function tell(error: Error) {
    if (!isSessionChanged(error)) toast(errorMessage(error));
  }

  const count = useSubmit({
    send: () => fetchDeletePreview(application.id),
    onSuccess: setPreview,
    onError: tell,
  });

  const remove = useSubmit({
    once: true,
    send: async () => {
      await getAccessToken();
      requireSameUser(userId);
      await deleteApplication(application.id).catch((error) => {
        // 그새 다른 곳에서 지웠다.
        if (!(error instanceof ApiError && error.status === 404)) throw error;
      });
      requireSameUser(userId);
    },
    onSuccess: () => {
      toast("지원을 지웠어요");
      // 지운 지원의 상세는 다시 부르지 않는다. 목록으로 가기 전에 "찾는 지원이 없어요"가 보인다.
      client.invalidateQueries({
        queryKey: ["applications"],
        predicate: ({ queryKey }) => queryKey[1] !== "detail",
      });
      for (const queryKey of [
        ["postings"],
        ["posting", String(application.posting.id)],
        ["documents"],
        ["document"],
        ["analyses"],
      ]) {
        client.invalidateQueries({ queryKey });
      }
    },
    onError: tell,
    move: { onSuccess: () => router.replace("/applications") },
  });
  useCloseOnBack(preview !== null, () => {
    if (!remove.busy) close();
  });

  return (
    <section className="card row between wrap" aria-label="지원 삭제">
      <div>
        <b>지원 삭제</b>
        <div className="text-sub">
          진행 기록과 일정이 함께 지워지고, 공고는 담기 전으로 돌아가요. 내 문서의 파일은 지우지
          않아요.
        </div>
      </div>
      <button type="button" className="btn danger sm" onClick={() => count.submit(undefined)}>
        지원 삭제
      </button>
      <ConfirmDialog
        open={preview !== null}
        onClose={close}
        title="지원을 지울까요?"
        description={
          preview && (
            <>
              {lostWith(preview)}가 함께 지워져요.
              {preview.exclusiveFileCount > 0 &&
                ` 이 공고에서만 올린 파일 ${preview.exclusiveFileCount}개도 지워져요.`}{" "}
              공고는 담기 전으로 돌아가고, 내 문서의 파일은 그대로예요.
            </>
          )
        }
        confirmLabel="삭제"
        pending={remove.busy}
        onConfirm={() => remove.submit(undefined)}
      />
    </section>
  );
}
