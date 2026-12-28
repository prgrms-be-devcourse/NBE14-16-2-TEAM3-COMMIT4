"use client";

import { useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { type MouseEvent, type SyntheticEvent, useEffect, useRef, useState } from "react";

import { Dialog } from "@/components/dialog";
import dialogStyles from "@/components/dialog.module.css";
import { LoginLock, useRequireLogin } from "@/components/login-prompt";
import { useToast } from "@/components/toast";
import { useCloseOnBack } from "@/components/use-close-on-back";
import { ApiError } from "@/lib/api/client";
import { isTimeout } from "@/lib/api/request";
import { useSession } from "@/lib/auth/session";
import { requireSameUser } from "@/lib/auth/token";

import { addPosting, previewPosting } from "../_lib/api";
import type { PostingImportPreview, PostingImportRequest } from "../_lib/types";

/** 확인 칸이 나온 뒤 이 시간 동안은 '추가'를 눌러도 받지 않는다. */
const CONFIRM_GUARD_MS = 500;

/** '공고 가져오기' 버튼과 창. */
export function ImportPosting() {
  const requireLogin = useRequireLogin();
  const { user } = useSession();
  // 창을 연 회원. 닫혀 있으면 null 이다.
  const [owner, setOwner] = useState<number | null>(null);
  const close = () => setOwner(null);
  useCloseOnBack(owner !== null, close);

  // 회원이 바뀌거나 로그인이 풀리면 닫는다. 앞사람이 넣은 값을 남기지 않는다.
  if (owner !== null && user?.id !== owner) close();

  return (
    <>
      <button
        type="button"
        className="btn"
        onClick={() => requireLogin(() => setOwner(user?.id ?? null))}
      >
        공고 가져오기
        <LoginLock />
      </button>
      {/* 열 때마다 새로 만들어 빈 창에서 시작한다. */}
      {owner !== null && <ImportDialog userId={owner} onClose={close} />}
    </>
  );
}

/** 화면이 새 회원을 그리기 전에도 알 수 있게 로그인 쪽에 묻는다. */
function isStillUser(userId: number) {
  try {
    requireSameUser(userId);
    return true;
  } catch {
    return false;
  }
}

function ImportDialog({ userId, onClose }: { userId: number; onClose: () => void }) {
  const router = useRouter();
  const queryClient = useQueryClient();
  const toast = useToast();
  const [url, setUrl] = useState("");
  const [preview, setPreview] = useState<PostingImportPreview | null>(null);
  const [busy, setBusy] = useState<"reading" | "adding" | null>(null);
  // 상태는 다음에 그릴 때 바뀌어서, 빠르게 두 번 누르는 것은 이것으로 막는다.
  const locked = useRef(false);
  const shown = useRef(true);
  const reading = useRef<AbortController>(null);
  const confirmShownAt = useRef(0);

  // 닫으면 읽기는 끊는다. 이미 보낸 추가는 끊지 않는다.
  useEffect(() => {
    shown.current = true;
    return () => {
      shown.current = false;
      reading.current?.abort();
    };
  }, []);

  async function read() {
    if (locked.current) return;
    locked.current = true;
    setBusy("reading");
    const controller = new AbortController();
    reading.current = controller;
    const address = url.trim();
    try {
      const found = await previewPosting(address, controller.signal);
      if (controller.signal.aborted) return;
      // 추가 요청은 회사와 제목이 있어야 한다. 비었으면 있는 공고라도 채우게 한다.
      const complete = found.companyName?.trim() && found.title?.trim();
      if (found.existingPostingId === null || !complete) {
        confirmShownAt.current = Date.now();
        setPreview(found);
      } else {
        // 이미 있는 공고는 고칠 것이 없어 바로 담는다.
        await add({
          url: address,
          companyName: found.companyName!,
          title: found.title!,
          deadline: found.deadline,
        });
        return;
      }
    } catch (error) {
      if (controller.signal.aborted) return;
      toast(errorText(error));
    }
    locked.current = false;
    setBusy(null);
  }

  async function add(request: PostingImportRequest) {
    // 앞사람이 하려던 일을 새 회원으로 하지 않고, 그 결과도 알리지 않는다.
    if (!isStillUser(userId)) return;
    setBusy("adding");
    try {
      const { postingId, created } = await addPosting(request);
      if (!isStillUser(userId)) return;
      void queryClient.invalidateQueries({ queryKey: ["postings"] });
      void queryClient.invalidateQueries({ queryKey: ["posting", String(postingId)] });
      toast(
        created
          ? "공고를 가져와서 담았어요. '준비 중'에 들어갔어요"
          : "이미 있는 공고라서 그 공고를 담았어요",
      );
      // 그사이 창을 닫았으면 보던 화면에 둔다.
      if (shown.current) {
        onClose();
        router.push(`/jobs/${postingId}`);
      }
    } catch (error) {
      if (!isStillUser(userId)) return;
      if (isTimeout(error)) {
        // 답만 늦었으면 담겼을 수 있다.
        void queryClient.invalidateQueries({ queryKey: ["postings"] });
        toast("서버가 답하지 않아요. 담겼을 수 있으니 목록을 확인해 주세요.");
      } else {
        toast(errorText(error));
      }
      locked.current = false;
      setBusy(null);
    }
  }

  function submit(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!preview) {
      void read();
      return;
    }
    if (locked.current) return;
    const form = new FormData(event.currentTarget);
    const companyName = String(form.get("companyName")).trim();
    const title = String(form.get("title")).trim();
    if (!companyName || !title) {
      toast(companyName ? "공고 제목을 입력해 주세요" : "회사를 입력해 주세요");
      return;
    }
    locked.current = true;
    void add({
      url: url.trim(),
      companyName,
      title,
      deadline: String(form.get("deadline")) || null,
    });
  }

  // '가져오기' 자리에 '추가'가 나온다. 기다리다 다시 누른 것이 확인 없이 담기지 않게 한다.
  // 키보드로 누른 클릭(`detail` 0)은 막지 않는다.
  function ignoreEarlyClick(event: MouseEvent) {
    if (preview && event.detail > 0 && Date.now() - confirmShownAt.current < CONFIRM_GUARD_MS) {
      event.preventDefault();
    }
  }

  const adding = busy === "adding";

  return (
    <Dialog
      open
      onClose={onClose}
      title={preview ? "읽어 온 내용을 확인해 주세요" : "공고 가져오기"}
    >
      <p className={`text-sub ${dialogStyles.description}`}>
        {!preview
          ? "채용 공고 주소를 붙여 넣어 주세요. 가져온 공고는 나에게만 보이고, 바로 담겨요."
          : preview.existingPostingId === null
            ? "틀린 곳은 고친 뒤 '추가'를 눌러 주세요. 추가하면 바로 담겨요."
            : "이미 있는 공고예요. 빈 칸을 채우고 '추가'를 누르면 담을게요."}
      </p>
      <form className="col" onSubmit={submit}>
        {preview ? (
          <Fields key="fields" preview={preview} readOnly={adding} />
        ) : (
          <div key="url" className="col">
            <label className="field">
              공고 주소
              <input
                type="url"
                name="url"
                required
                maxLength={2000}
                placeholder="https://"
                value={url}
                readOnly={busy !== null}
                onChange={(event) => setUrl(event.target.value)}
              />
            </label>
            <p className="hint">
              회사 채용 페이지의 공고 주소를 넣어 주세요. 새 공고는 하루 30개까지 가져올 수 있고,
              이미 정리된 공고는 세지 않아요.
            </p>
          </div>
        )}
        {busy && (
          <div role="status">
            <div className="spinner" aria-hidden="true" />
            {adding && !preview && <p>이미 있는 공고예요. 담을게요</p>}
            <p className="text-sub">
              {adding ? "공고를 추가하고 있어요" : "공고를 읽고 있어요. 20초쯤 걸릴 수 있어요"}
            </p>
            {adding && <p className="text-sub">닫아도 계속 추가돼요</p>}
          </div>
        )}
        <div className={`row ${dialogStyles.actions}`}>
          <button type="button" className="btn" onClick={onClose}>
            취소
          </button>
          {/* `disabled`로 막으면 누른 버튼이 키보드 위치를 잃는다. */}
          <button
            type="submit"
            className={`btn primary ${busy ? dialogStyles.waiting : ""}`}
            aria-disabled={busy !== null}
            onClick={ignoreEarlyClick}
          >
            {preview ? "추가" : "가져오기"}
          </button>
        </div>
      </form>
    </Dialog>
  );
}

/** 읽어 온 값을 고치는 칸. 처음에는 못 읽은 첫 칸에 둔다. */
function Fields({ preview, readOnly }: { preview: PostingImportPreview; readOnly: boolean }) {
  const { companyName, title, deadline } = preview;
  const first = !companyName ? "company" : !title ? "title" : !deadline ? "deadline" : "company";

  return (
    <>
      <label className="field">
        회사
        <input
          type="text"
          name="companyName"
          required
          maxLength={100}
          defaultValue={companyName ?? ""}
          readOnly={readOnly}
          autoFocus={first === "company"}
        />
      </label>
      <label className="field">
        공고 제목
        <input
          type="text"
          name="title"
          required
          maxLength={200}
          defaultValue={title ?? ""}
          readOnly={readOnly}
          autoFocus={first === "title"}
        />
      </label>
      <label className="field">
        <span>
          마감일 <small>비우면 상시 채용</small>
        </span>
        <input
          type="date"
          name="deadline"
          min="2000-01-01"
          max="9999-12-31"
          defaultValue={deadline ?? ""}
          readOnly={readOnly}
          autoFocus={first === "deadline"}
        />
      </label>
    </>
  );
}

function errorText(error: unknown) {
  if (!(error instanceof ApiError)) return "잠시 뒤에 다시 시도해 주세요";
  if (error.code === "DAILY_IMPORT_LIMIT_EXCEEDED") {
    return `${error.message} 자정이 지나면 다시 가져올 수 있어요.`;
  }
  return error.fieldErrors[0]?.reason ?? error.message;
}
