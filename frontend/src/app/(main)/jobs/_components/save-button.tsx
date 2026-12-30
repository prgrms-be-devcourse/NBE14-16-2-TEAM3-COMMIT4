import { type QueryClient, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { useSubmit } from "@/app/(auth)/_lib/use-submit";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { LoginLock, useRequireLogin } from "@/components/login-prompt";
import { useToast } from "@/components/toast";
import { useCloseOnBack } from "@/components/use-close-on-back";
import { ApiError } from "@/lib/api/client";
import { useSession } from "@/lib/auth/session";
import { getAccessToken, isSessionChanged, requireSameUser } from "@/lib/auth/token";

import { deleteApplication, fetchDeletePreview } from "../../applications/_lib/api";
import { lostWith } from "../../applications/_lib/format";
import { savePosting } from "../_lib/api";
import type { PostingList, PostingSummary } from "../_lib/types";
import { BookmarkIcon } from "./icons";

type Request = { userId: number; postingId: number } & (
  { kind: "save" } | { kind: "remove"; applicationId: number; confirmed: boolean }
);

/** 지원과 함께 지워지는 것을 알리며 물을 때의 글과, 그때 본 지원 번호. */
type Question = { applicationId: number; description: string };

/** 바뀐 뒤의 담은 상태. `question` 이 있으면 함께 지워지는 것이 있어 아직 빼지 않았다. */
type Result = { saved: PostingSummary["myApplication"] } | { question: Question };

/** 지원이 이미 없다는 답. 경로가 없는 것처럼 다른 까닭의 404 는 실패다. */
const isGone = (error: unknown) =>
  error instanceof ApiError && error.status === 404 && error.code === "NOT_FOUND";

/** 뺄 때 지워지는 것을 알리는 글. 지울 것이 없으면 빈 글자. 담을 때 생긴 진행 기록 한 줄은 치지 않는다. */
async function describeLoss(applicationId: number) {
  const preview = await fetchDeletePreview(applicationId);
  const historyCount = preview.historyCount > 1 ? preview.historyCount : 0;
  const lost = lostWith({ ...preview, historyCount });
  const files = preview.exclusiveFileCount;
  if (!files) return lost && `${lost}가 함께 지워져요.`;
  const onlyHere = `이 공고에서만 올린 파일 ${files}개`;
  return lost ? `${lost}가 함께 지워져요. ${onlyHere}도 지워져요.` : `${onlyHere}가 함께 지워져요.`;
}

async function send(request: Request): Promise<Result> {
  await getAccessToken();
  requireSameUser(request.userId);
  if (request.kind === "save") {
    return { saved: await savePosting(request.postingId) };
  }
  const { applicationId, confirmed } = request;
  try {
    if (!confirmed) {
      const description = await describeLoss(applicationId);
      if (description) return { question: { applicationId, description } };
      requireSameUser(request.userId);
    }
    await deleteApplication(applicationId);
  } catch (error) {
    // 그새 다른 곳에서 뺐으면 뺀 것으로 본다. 미리보기가 그렇게 답하면 삭제를 보내지 않는다.
    if (!isGone(error)) throw error;
  }
  return { saved: null };
}

/** 받아 둔 목록과 상세의 담은 상태를 바꾸고, 담기와 빼기에 따라 달라지는 것을 다시 받게 한다. */
async function apply(
  client: QueryClient,
  postingId: number,
  myApplication: PostingSummary["myApplication"],
) {
  const change = <T extends PostingSummary>(posting: T) =>
    posting.id === postingId ? { ...posting, myApplication } : posting;
  const keys = [["postings"], ["posting", String(postingId)]];
  // 먼저 보낸 조회의 늦은 답이 바꾼 상태를 덮지 않게 끊는다.
  await Promise.all(keys.map((queryKey) => client.cancelQueries({ queryKey })));
  client.setQueriesData<{ pages: PostingList[]; pageParams: unknown[] }>(
    { queryKey: ["postings"] },
    (data) =>
      data && {
        ...data,
        pages: data.pages.map((page) => ({ ...page, items: page.items.map(change) })),
      },
  );
  client.setQueriesData<PostingSummary>(
    { queryKey: ["posting", String(postingId)] },
    (data) => data && change(data),
  );
}

function refresh(client: QueryClient, { kind, postingId }: Request) {
  // 지원을 지우면 그 분석도 지워진다. 어느 것인지 모르므로 받아 둔 분석 상세를 모두 버린다.
  if (kind === "remove") client.removeQueries({ queryKey: ["analysis"] });
  for (const queryKey of [
    ["postings"],
    ["posting", String(postingId)],
    ["applications"],
    ["home"],
    ["calendar"],
    ["documents"],
    ["document"],
    ["analyses"],
  ]) {
    void client.invalidateQueries({ queryKey });
  }
}

/** 담기와 빼기 버튼. 지원 완료부터는 지원 상세에서만 지우므로 버튼이 없다. */
export function SaveButton({
  posting,
  icon = false,
}: {
  posting: PostingSummary;
  /** 목록 카드의 그림 버튼 */
  icon?: boolean;
}) {
  const { id, company, myApplication } = posting;
  const client = useQueryClient();
  const toast = useToast();
  const requireLogin = useRequireLogin();
  const { user } = useSession();
  const [question, setQuestion] = useState<Question | null>(null);
  const close = () => setQuestion(null);

  const change = useSubmit({
    send: async (request: Request) => {
      const result = await send(request);
      if ("saved" in result) {
        requireSameUser(request.userId);
        await apply(client, id, result.saved);
      }
      return result;
    },
    onSuccess: (result, request) => {
      if ("question" in result) {
        setQuestion(result.question);
        return;
      }
      close();
      refresh(client, request);
      toast(
        request.kind === "save"
          ? "공고를 담았어요. 지원 현황의 '준비 중'에 들어갔어요"
          : "담은 공고에서 뺐어요",
      );
    },
    onError: (error, request) => {
      if (isSessionChanged(error)) return;
      close();
      toast(errorMessage(error));
      // 답만 늦었거나 다른 곳에서 바뀌었을 수 있다.
      refresh(client, request);
    },
  });
  useCloseOnBack(question !== null, () => {
    if (!change.busy) close();
  });

  if (myApplication && myApplication.status !== "PREPARING") {
    return null;
  }

  function press() {
    requireLogin(() => {
      const userId = user!.id;
      change.submit(
        myApplication
          ? {
              userId,
              postingId: id,
              kind: "remove",
              applicationId: myApplication.id,
              confirmed: false,
            }
          : { userId, postingId: id, kind: "save" },
      );
    });
  }

  const pressed = Boolean(myApplication);
  return (
    <>
      {/* `disabled` 로 막으면 누른 버튼이 키보드 위치를 잃는다. 두 번 누름은 useSubmit 이 막는다. */}
      <button
        type="button"
        className={`${icon ? "icon-btn sm" : "btn"}${pressed ? " is-active" : ""}`}
        aria-pressed={pressed}
        aria-disabled={change.busy}
        aria-label={
          icon
            ? `${company.name} ${posting.title} ${pressed ? "담은 공고에서 빼기" : "공고 담기"}`
            : undefined
        }
        onClick={press}
      >
        {icon ? <BookmarkIcon /> : pressed ? "★ 담음" : "☆ 담기"}
        <LoginLock />
      </button>
      {question && myApplication && (
        <ConfirmDialog
          open
          onClose={close}
          title="담은 공고에서 뺄까요?"
          description={question.description}
          confirmLabel="빼기"
          pending={change.busy}
          onConfirm={() =>
            change.submit({
              userId: user!.id,
              postingId: id,
              kind: "remove",
              applicationId: question.applicationId,
              confirmed: true,
            })
          }
        />
      )}
    </>
  );
}
