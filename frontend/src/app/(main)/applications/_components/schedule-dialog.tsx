import { useQueryClient } from "@tanstack/react-query";
import { type SyntheticEvent, useState } from "react";

import { SubmitButton } from "@/app/(auth)/_components/submit-button";
import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { useSubmit } from "@/app/(auth)/_lib/use-submit";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { Dialog } from "@/components/dialog";
import dialogStyles from "@/components/dialog.module.css";
import { useToast } from "@/components/toast";
import { useCloseOnBack } from "@/components/use-close-on-back";
import { ApiError } from "@/lib/api/client";
import { getAccessToken, isSessionChanged, requireSameUser } from "@/lib/auth/token";

import { mayBeSaved } from "../../documents/_components/upload-dialog";
import { APPLICATION_STATUSES, kstDate } from "../../jobs/_lib/format";
import {
  type ApplicationSummary,
  createSchedule,
  deleteSchedule,
  type SavedSchedule,
  type Schedule,
  type ScheduleInput,
  updateSchedule,
} from "../_lib/api";
import { SCHEDULE_KINDS } from "../_lib/format";

const MAY_BE_ADDED = "서버의 답을 받지 못했어요. 이미 추가됐을 수 있으니 진행 단계를 확인해 주세요";

function overlapMessage([first, ...rest]: SavedSchedule["overlaps"]) {
  const others = rest.length > 0 ? ` 외 ${rest.length}개` : "";
  return `'${first.title}'${others} 일정과 시간이 겹쳐요`;
}

export type ScheduleTarget = Pick<ApplicationSummary, "id" | "status"> & {
  posting: Pick<ApplicationSummary["posting"], "companyName" | "title">;
};

/** 일정을 추가하거나 고치는 창. `schedule`이 없으면 추가한다. */
export function ScheduleDialog({
  applications,
  schedule,
  userId,
  onClose,
}: {
  applications: [ScheduleTarget, ...ScheduleTarget[]];
  schedule?: Schedule;
  userId: number;
  onClose: () => void;
}) {
  const client = useQueryClient();
  const toast = useToast();
  const [asking, setAsking] = useState(false);
  const [first] = applications;
  const choosing = applications.length > 1;

  async function refresh() {
    const keys = [["applications"], ["calendar"], ["home"]];
    // 처음 받는 중이면 `invalidateQueries`가 그 요청의 답을 그대로 쓰므로 먼저 취소한다.
    await Promise.all(keys.map((queryKey) => client.cancelQueries({ queryKey })));
    await Promise.all(keys.map((queryKey) => client.invalidateQueries({ queryKey })));
  }

  async function asSameUser<Result>(send: () => Promise<Result>) {
    try {
      // 토큰부터 준비한다. 여기서 실패하면 요청은 보내지도 않은 것이다.
      await getAccessToken();
      requireSameUser(userId);
      return await send();
    } finally {
      // 기다리는 사이에 회원이 바뀌었으면 결과를 새 회원에게 알리지 않는다.
      requireSameUser(userId);
    }
  }

  function tell(error: Error) {
    if (isSessionChanged(error)) return;
    void refresh();
    toast(errorMessage(error));
  }

  const save = useSubmit({
    once: true,
    send: ({ applicationId, input }: { applicationId: number; input: ScheduleInput }) =>
      asSameUser(() =>
        schedule ? updateSchedule(schedule.id, input) : createSchedule(applicationId, input),
      ),
    onSuccess: ({ overlaps }) => {
      void refresh();
      const done = schedule ? "일정을 고쳤어요" : "일정을 추가했어요";
      toast(overlaps.length > 0 ? overlapMessage(overlaps) : done);
    },
    onError: (error) => {
      // 다시 보내면 두 개가 생길 수 있어서 창을 닫고 먼저 확인하게 한다. 고치기는 다시 보내도 된다.
      if (schedule || !mayBeSaved(error)) return tell(error);
      void refresh();
      toast(MAY_BE_ADDED);
      onClose();
    },
    move: { onSuccess: onClose },
  });

  const remove = useSubmit({
    once: true,
    send: (id: number) =>
      asSameUser(() =>
        deleteSchedule(id).catch((error) => {
          // 그새 다른 곳에서 지웠다.
          if (!(error instanceof ApiError && error.status === 404)) throw error;
        }),
      ),
    onSuccess: () => {
      void refresh();
      toast("일정을 지웠어요");
    },
    onError: tell,
    move: { onSuccess: onClose },
  });

  const busy = save.busy || remove.busy;
  const close = () => {
    if (!busy) onClose();
  };
  useCloseOnBack(true, close);

  function submit(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const text = (name: string) => String(form.get(name) ?? "").trim();
    const startTime = text("startTime") || null;
    const endTime = text("endTime") || null;
    if (endTime && !startTime) return toast("끝 시간을 넣으려면 시작 시간도 넣어 주세요");
    if (endTime && startTime && endTime <= startTime) {
      return toast("끝 시간은 시작 시간보다 늦어야 해요");
    }
    save.submit({
      applicationId: choosing ? Number(text("applicationId")) : first.id,
      input: {
        kind: text("kind") as ScheduleInput["kind"],
        title: text("title") || null,
        date: text("date"),
        startTime,
        endTime,
      },
    });
  }

  return (
    <>
      <Dialog
        open
        onClose={close}
        dismissible={!busy}
        title={schedule ? "일정 고치기" : "일정 추가"}
      >
        <form className="col" onSubmit={submit}>
          {choosing ? (
            <label className="field">
              어느 지원의 일정인가요
              <select name="applicationId" required defaultValue="">
                <option value="" disabled>
                  지원을 골라 주세요
                </option>
                {applications.map(({ id, posting, status }) => (
                  <option key={id} value={id}>
                    {posting.companyName} · {posting.title} ({APPLICATION_STATUSES[status].name})
                  </option>
                ))}
              </select>
            </label>
          ) : (
            <p className="text-sub">
              {first.posting.companyName}, {first.posting.title},{" "}
              {APPLICATION_STATUSES[first.status].name} 단계
            </p>
          )}
          <div className="grid grid-2">
            <label className="field">
              종류
              <select name="kind" defaultValue={schedule?.kind ?? "INTERVIEW"}>
                {Object.entries(SCHEDULE_KINDS).map(([kind, { name }]) => (
                  <option key={kind} value={kind}>
                    {name}
                  </option>
                ))}
              </select>
            </label>
            <label className="field">
              날짜
              <input
                type="date"
                name="date"
                required
                defaultValue={schedule?.date ?? kstDate(new Date())}
              />
            </label>
          </div>
          <label className="field">
            <span>
              제목 <small>비우면 &apos;회사 이름 + 종류&apos;로 채워요</small>
            </span>
            <input
              type="text"
              name="title"
              maxLength={100}
              placeholder="예: 1차 면접"
              defaultValue={schedule?.title}
            />
          </label>
          <div className="grid grid-2">
            <label className="field">
              <span>
                시작 시간 <small>선택</small>
              </span>
              <input type="time" name="startTime" defaultValue={schedule?.startTime ?? ""} />
            </label>
            <label className="field">
              <span>
                끝 시간 <small>선택</small>
              </span>
              <input type="time" name="endTime" defaultValue={schedule?.endTime ?? ""} />
            </label>
          </div>
          <div className={`row ${dialogStyles.actions}`}>
            {schedule && (
              <>
                <button
                  type="button"
                  className="btn danger"
                  aria-disabled={busy}
                  onClick={() => !busy && setAsking(true)}
                >
                  삭제
                </button>
                <span className="grow" />
              </>
            )}
            <button type="button" className="btn" aria-disabled={busy} onClick={close}>
              취소
            </button>
            <SubmitButton busy={busy}>저장</SubmitButton>
          </div>
        </form>
      </Dialog>
      {schedule && (
        <ConfirmDialog
          open={asking}
          onClose={() => setAsking(false)}
          title="일정을 지울까요?"
          description={`'${schedule.title}' 일정이 진행 단계와 달력에서 사라져요.`}
          confirmLabel="삭제"
          pending={remove.busy}
          onConfirm={() => remove.submit(schedule.id)}
        />
      )}
    </>
  );
}
