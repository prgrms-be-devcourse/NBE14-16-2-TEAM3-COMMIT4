import { queryOptions, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useId, useRef } from "react";

import { useToast } from "@/components/toast";
import { apiFetch } from "@/lib/api/client";

import styles from "./my-page.module.css";
import { PaneState } from "./pane-state";
import { SwitchRow } from "./switch-row";

/** 알림 설정(명세 7-5). 시점이 빈 배열이면 그 알림을 받지 않는다. */
type Settings = {
  webEnabled: boolean;
  recommendEnabled: boolean;
  scheduleAlertDays: number[];
  deadlineAlertDays: number[];
};

const PATH = "/users/me/notification-settings";
const SAVE_KEY = ["notification-settings", "save"];

const settingsQuery = (userId: number) =>
  queryOptions({
    queryKey: ["notification-settings", userId],
    queryFn: ({ signal }) => apiFetch<Settings>(PATH, { signal }),
  });

const DAYS = [
  { value: 0, label: "당일" },
  { value: 1, label: "1일 전" },
  { value: 3, label: "3일 전" },
  { value: 7, label: "7일 전" },
];
/** 가입할 때의 값. 껐던 일정·마감 알림을 다시 켤 때 쓴다. */
const FIRST_DAYS = [3];

/** 알림 설정. 저장 버튼 없이 누르면 바로 저장한다. */
export function NotificationPane({ userId }: { userId: number }) {
  const { data: settings, error, refetch } = useQuery(settingsQuery(userId));
  return (
    <>
      <h2>알림 설정</h2>
      {settings ? (
        <SettingsList userId={userId} settings={settings} />
      ) : (
        <PaneState error={error} onRetry={refetch} />
      )}
    </>
  );
}

function SettingsList({ userId, settings }: { userId: number; settings: Settings }) {
  const change = useSaveSettings(userId);
  const { webEnabled, recommendEnabled, scheduleAlertDays, deadlineAlertDays } = settings;
  const alertsOn = scheduleAlertDays.length + deadlineAlertDays.length > 0;
  // 서버에는 켜고 끄는 칸이 없어 끄면 시점이 지워진다. 실수로 껐다 켠 사람을 위해 기억해 둔다.
  const lastDays = useRef({ scheduleAlertDays: FIRST_DAYS, deadlineAlertDays: FIRST_DAYS });

  function toggleAlerts(on: boolean) {
    if (on) return change(lastDays.current);
    lastDays.current = { scheduleAlertDays, deadlineAlertDays };
    change({ scheduleAlertDays: [], deadlineAlertDays: [] });
  }

  return (
    <>
      <div>
        <SwitchRow
          label="웹 알림"
          description="끄면 모든 알림을 받지 않아요"
          on={webEnabled}
          onChange={(on) => change({ webEnabled: on })}
        />
        <SwitchRow
          label="추천 공고 알림"
          description="새 추천 공고를 한 번에 묶어 알려요"
          on={recommendEnabled}
          onChange={(on) => change({ recommendEnabled: on })}
        />
        <SwitchRow
          label="일정·마감 알림"
          description="일정과 담은 공고의 마감을 알려요. 최종 합격, 불합격인 지원은 알리지 않아요"
          on={alertsOn}
          onChange={toggleAlerts}
        />
        <DaysRow
          label="일정 알림 시점"
          days={scheduleAlertDays}
          onChange={(days) => change({ scheduleAlertDays: days })}
        />
        <DaysRow
          label="마감 알림 시점"
          days={deadlineAlertDays}
          onChange={(days) => change({ deadlineAlertDays: days })}
        />
        {/* 미정: 어떤 메신저로 보낼지 정해지지 않았다. */}
        <div className="list-row">
          <div className="grow">
            <b>메신저 앱 연동</b>
            <div className="text-sub">
              카카오톡, 슬랙, 디스코드 중 무엇으로 보낼지 아직 정하지 않았어요
            </div>
          </div>
          <span className="tag">준비 중</span>
        </div>
      </div>
      <p className="text-sub">공고마다 마감 알림을 끄려면 담은 공고의 종 버튼을 눌러요.</p>
    </>
  );
}

function DaysRow({
  label,
  days,
  onChange,
}: {
  label: string;
  days: number[];
  onChange: (days: number[]) => void;
}) {
  const id = useId();
  const toggle = (day: number) =>
    onChange(
      days.includes(day)
        ? days.filter((other) => other !== day)
        : [...days, day].sort((a, b) => a - b),
    );
  return (
    <div className="list-row wrap">
      <div className={styles.daysLabel}>
        <b id={id}>{label}</b>
        <div className="text-sub">여러 개 고를 수 있어요</div>
      </div>
      <div className="tags" role="group" aria-labelledby={id}>
        {DAYS.map(({ value, label: day }) => {
          const on = days.includes(value);
          return (
            <button
              key={value}
              type="button"
              className={`btn sm ${on ? "primary" : ""}`}
              aria-pressed={on}
              onClick={() => toggle(value)}
            >
              {day}
            </button>
          );
        })}
      </div>
    </div>
  );
}

/** 바뀐 칸을 화면에 먼저 보여 주고 저장한다. 서버는 전체를 받으므로 나머지 칸도 함께 보낸다. */
function useSaveSettings(userId: number) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const { queryKey } = settingsQuery(userId);
  const { mutate } = useMutation({
    mutationKey: SAVE_KEY,
    mutationFn: (settings: Settings) =>
      apiFetch<Settings>(PATH, { method: "PUT", body: JSON.stringify(settings) }),
    // 빠르게 여러 번 눌러도 누른 순서대로 하나씩 저장한다.
    scope: { id: "notification-settings" },
    networkMode: "always",
    onError: () => {
      toast("알림 설정을 저장하지 못했어요");
      // 뒤에 저장할 것이 더 있으면 그것이 전체를 다시 보낸다. 마지막이면 서버의 값으로 되돌린다.
      if (queryClient.isMutating({ mutationKey: SAVE_KEY }) === 1) {
        void queryClient.resetQueries({ queryKey });
      }
    },
  });

  return (changed: Partial<Settings>) => {
    void queryClient.cancelQueries({ queryKey });
    const current = queryClient.getQueryData(queryKey);
    if (!current) return;
    const next = { ...current, ...changed };
    queryClient.setQueryData(queryKey, next);
    mutate(next);
  };
}
