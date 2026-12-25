import { queryOptions, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { type ComponentProps, useId } from "react";

import { useToast } from "@/components/toast";
import { apiFetch } from "@/lib/api/client";
import { QUICK_TIMEOUT_MS } from "@/lib/api/request";
import { retryUnlessTimeout } from "@/lib/auth/account";
import { isSessionChanged, requireSameUser } from "@/lib/auth/token";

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
export type AlertDays = Pick<Settings, "scheduleAlertDays" | "deadlineAlertDays">;

const PATH = "/users/me/notification-settings";
const timeoutMs = QUICK_TIMEOUT_MS;

const settingsQuery = (userId: number) =>
  queryOptions({
    queryKey: ["notification-settings", userId],
    queryFn: ({ signal }) => apiFetch<Settings>(PATH, { signal, timeoutMs }),
    retry: retryUnlessTimeout,
    // 다른 기기에서 바꿨을 수 있어 열 때마다 다시 읽는다.
    staleTime: 0,
  });

const saveKey = (userId: number) => ["notification-settings", userId, "save"];

const DAYS = [
  { value: 0, label: "당일" },
  { value: 1, label: "1일 전" },
  { value: 3, label: "3일 전" },
  { value: 7, label: "7일 전" },
];
/** 가입할 때의 값. 껐던 일정·마감 알림을 다시 켤 때 쓴다. */
export const FIRST_ALERT_DAYS: AlertDays = { scheduleAlertDays: [3], deadlineAlertDays: [3] };

/** 알림 설정. 저장 버튼 없이 누르면 바로 저장한다. */
export function NotificationPane({
  userId,
  ...lastDays
}: {
  userId: number;
  /** 일정·마감 알림을 끄기 전의 시점. 다른 탭에 다녀와도 남도록 창이 기억한다. */
  daysBeforeOff: AlertDays;
  onAlertsOff: (days: AlertDays) => void;
}) {
  const queryClient = useQueryClient();
  const {
    data: settings,
    error,
    refetch,
  } = useQuery({
    ...settingsQuery(userId),
    // 저장이 끝나기 전에 읽으면 먼저 보여 준 새 값을 옛 값으로 덮는다. 끝나면 서버의 값이 들어온다.
    refetchOnMount: () => queryClient.isMutating({ mutationKey: saveKey(userId) }) === 0,
  });
  return (
    <>
      <h2>알림 설정</h2>
      {settings ? (
        <SettingsList userId={userId} settings={settings} {...lastDays} />
      ) : (
        <PaneState error={error} onRetry={refetch} />
      )}
    </>
  );
}

function SettingsList({
  userId,
  settings,
  daysBeforeOff,
  onAlertsOff,
}: ComponentProps<typeof NotificationPane> & { settings: Settings }) {
  const change = useSaveSettings(userId);
  const { webEnabled, recommendEnabled, scheduleAlertDays, deadlineAlertDays } = settings;
  const alertsOn = scheduleAlertDays.length + deadlineAlertDays.length > 0;
  // 서버에는 켜고 끄는 칸이 없어 끄면 시점이 지워진다. 실수로 껐다 켠 사람을 위해 기억해 둔다.

  function toggleAlerts(on: boolean) {
    if (on) return change(daysBeforeOff);
    onAlertsOff({ scheduleAlertDays, deadlineAlertDays });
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

/**
 * 바뀐 칸을 화면에 먼저 보여 주고 저장한다.
 *
 * 서버는 전체를 받는다. 이 화면이 가진 나머지 칸은 오래됐을 수 있어서(다른 기기에서 바꿈) 저장하기 직전에
 * 다시 읽어 바뀐 칸만 얹는다.
 */
function useSaveSettings(userId: number) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const { queryKey } = settingsQuery(userId);
  /** 뒤에 저장할 것이 더 있으면 서버의 값을 아직 화면에 쓰지 않는다. */
  const isLast = () => queryClient.isMutating({ mutationKey: saveKey(userId) }) === 1;
  const { mutate } = useMutation({
    mutationKey: saveKey(userId),
    mutationFn: async (changed: Partial<Settings>) => {
      requireSameUser(userId);
      const latest = await apiFetch<Settings>(PATH, { timeoutMs });
      requireSameUser(userId);
      return apiFetch<Settings>(PATH, {
        method: "PUT",
        timeoutMs,
        body: JSON.stringify({ ...latest, ...changed }),
      });
    },
    // 빠르게 여러 번 눌러도 누른 순서대로 하나씩 저장한다.
    scope: { id: `notification-settings-${userId}` },
    networkMode: "always",
    onSuccess: async (saved) => {
      await queryClient.cancelQueries({ queryKey });
      if (isLast()) queryClient.setQueryData(queryKey, saved);
    },
    onError: (error) => {
      if (isSessionChanged(error)) return;
      toast("알림 설정을 저장하지 못했어요");
      if (isLast()) void queryClient.resetQueries({ queryKey });
    },
  });

  return (changed: Partial<Settings>) => {
    void queryClient.cancelQueries({ queryKey });
    const current = queryClient.getQueryData(queryKey);
    if (!current) return;
    queryClient.setQueryData(queryKey, { ...current, ...changed });
    mutate(changed);
  };
}
