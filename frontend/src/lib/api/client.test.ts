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
    mockFetch(json({ error: { code: "LOGIN_REQUIRED", message: "로그인이 필요해요." } }, 401));

    const error = await apiFetch("/me").catch((e: unknown) => e);
    expect(error).toMatchObject({
      status: 401,
      code: "LOGIN_REQUIRED",
      message: "로그인이 필요해요.",
      fieldErrors: [],
      details: {},
    });
  });

  it("실패 응답의 details 를 ApiError 에 담는다", async () => {
    mockFetch(
      json(
        {
          error: {
            code: "DOCUMENT_ATTACHED",
            message: "지원에 붙인 버전은 지울 수 없어요.",
            details: { applicationIds: [3, 7] },
          },
        },
        409,
      ),
    );

    const error = await apiFetch("/a").catch((e: unknown) => e);
    expect(error).toMatchObject({ code: "DOCUMENT_ATTACHED", details: { applicationIds: [3, 7] } });
  });

  it("실패 응답이 공통 모양이 아니면 UNKNOWN_ERROR 로 던진다", async () => {
    mockFetch(json({ code: "OLD_SHAPE", message: "예전 모양" }, 500));

    await expectApiError(apiFetch("/a"), 500, "UNKNOWN_ERROR");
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

  it("실패 응답의 fieldErrors 에서 모양이 맞는 항목만 남긴다", async () => {
    mockFetch(
      json(
        {
          error: {
            code: "VALIDATION_FAILED",
            message: "입력값을 확인해 주세요.",
            fieldErrors: [
              null,
              3,
              { field: "name", reason: "비어 있음" },
              { field: 1, reason: "x" },
            ],
          },
        },
        400,
      ),
    );

    const error = await apiFetch("/a").catch((e: unknown) => e);
    expect(error).toMatchObject({
      code: "VALIDATION_FAILED",
      fieldErrors: [{ field: "name", reason: "비어 있음" }],
    });
  });

  it("파일을 받을 때는 본문을 Blob 으로 돌려준다", async () => {
    mockFetch(new Response("%PDF", { headers: { "Content-Type": "application/pdf" } }));

    const file = await apiFetch<Blob>("/document-versions/1/file", { as: "blob" });
    expect(file.type).toBe("application/pdf");
    await expect(file.text()).resolves.toBe("%PDF");
  });

  it("파일을 받지 못하면 서버의 코드와 메시지로 던진다", async () => {
    mockFetch(json({ error: { code: "NOT_FOUND", message: "찾을 수 없어요." } }, 404));

    await expectApiError(apiFetch("/document-versions/1/file", { as: "blob" }), 404, "NOT_FOUND");
  });

  it("파일을 받다가 끊기면 NETWORK_ERROR 로 던진다", async () => {
    const response = new Response("%PDF");
    vi.spyOn(response, "blob").mockRejectedValue(new TypeError("network error"));
    mockFetch(response);

    await expectApiError(apiFetch("/document-versions/1/file", { as: "blob" }), 0, "NETWORK_ERROR");
  });
});
