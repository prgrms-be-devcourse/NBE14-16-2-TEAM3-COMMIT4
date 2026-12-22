import { afterEach, describe, expect, it, vi } from "vitest";

import { ApiError, apiFetch } from "./client";

function mockFetch(response: Response | Error | (() => Response)) {
  const fn = vi.fn(async () => {
    if (response instanceof Error) throw response;
    return typeof response === "function" ? response() : response;
  });
  vi.stubGlobal("fetch", fn);
  return fn;
}

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

async function expectApiError(promise: Promise<unknown>, status: number, code: string) {
  const error = await promise.catch((e: unknown) => e);
  expect(error).toBeInstanceOf(ApiError);
  expect(error).toMatchObject({ status, code });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("apiFetch", () => {
  it("성공 응답에서 data 만 돌려준다", async () => {
    const fetchMock = mockFetch(json({ success: true, data: { status: "UP" } }));

    await expect(apiFetch("/health")).resolves.toEqual({ status: "UP" });
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringMatching(/\/api\/v1\/health$/),
      expect.objectContaining({ credentials: "include" }),
    );
  });

  it("204 는 undefined 를 돌려준다", async () => {
    mockFetch(new Response(null, { status: 204 }));

    await expect(apiFetch("/items/1", { method: "DELETE" })).resolves.toBeUndefined();
  });

  it("실패 응답은 서버의 코드와 메시지를 담은 ApiError 로 던진다", async () => {
    mockFetch(json({ success: false, code: "COMMON_401", message: "로그인이 필요합니다." }, 401));

    const error = await apiFetch("/me").catch((e: unknown) => e);
    expect(error).toMatchObject({
      status: 401,
      code: "COMMON_401",
      message: "로그인이 필요합니다.",
    });
  });

  it("200 인데 본문이 HTML 이면 INVALID_RESPONSE 로 던진다", async () => {
    mockFetch(new Response("<html></html>", { status: 200 }));

    await expectApiError(apiFetch("/health"), 200, "INVALID_RESPONSE");
  });

  it("200 인데 공통 응답 모양이 아니면 INVALID_RESPONSE 로 던진다", async () => {
    mockFetch(json({}));

    await expectApiError(apiFetch("/health"), 200, "INVALID_RESPONSE");
  });

  it("서버에 닿지 못하면 NETWORK_ERROR 로 던진다", async () => {
    mockFetch(new TypeError("Failed to fetch"));

    await expectApiError(apiFetch("/health"), 0, "NETWORK_ERROR");
  });

  it("요청을 취소하면 원래의 취소 예외를 그대로 던진다", async () => {
    const controller = new AbortController();
    controller.abort();
    const abortError = new DOMException("aborted", "AbortError");
    mockFetch(abortError);

    await expect(apiFetch("/health", { signal: controller.signal })).rejects.toBe(abortError);
  });

  it("JSON 문자열 본문에만 Content-Type 을 붙인다", async () => {
    const fetchMock = mockFetch(() => json({ success: true, data: null }));

    await apiFetch("/a", { method: "POST", body: JSON.stringify({ a: 1 }) });
    await apiFetch("/b", { method: "POST", body: new URLSearchParams({ a: "1" }) });
    await apiFetch("/c", { method: "POST", body: new Blob(["x"], { type: "image/png" }) });

    const contentType = (call: number) =>
      new Headers((fetchMock.mock.calls[call] as unknown as [string, RequestInit])[1].headers).get(
        "Content-Type",
      );
    expect(contentType(0)).toBe("application/json");
    expect(contentType(1)).toBeNull();
    expect(contentType(2)).toBeNull();
  });
  it("본문을 읽는 도중 취소해도 원래의 취소 예외를 그대로 던진다", async () => {
    const controller = new AbortController();
    const abortError = new DOMException("aborted", "AbortError");
    const response = json({ success: true, data: null });
    vi.spyOn(response, "json").mockImplementation(async () => {
      controller.abort();
      throw abortError;
    });
    mockFetch(response);

    await expect(apiFetch("/health", { signal: controller.signal })).rejects.toBe(abortError);
  });

  it("실패 응답의 errors 에서 모양이 맞는 항목만 남긴다", async () => {
    mockFetch(
      json(
        {
          success: false,
          code: "COMMON_400",
          message: "입력값이 올바르지 않습니다.",
          errors: [null, 3, { field: "name", reason: "비어 있음" }, { field: 1, reason: "x" }],
        },
        400,
      ),
    );

    const error = await apiFetch("/a").catch((e: unknown) => e);
    expect(error).toMatchObject({ errors: [{ field: "name", reason: "비어 있음" }] });
  });
});
