import { REQUEST_TIMEOUT_MS } from './constants';

export interface HttpResult {
  status: number;
  headers: Headers;
  body: unknown;
}

export interface RequestOptions {
  headers?: Record<string, string>;
}

/** Black-box GET against a base URL. Always bounded by a timeout; the body is parsed as JSON when present. */
export async function get(
  baseUrl: string,
  path: string,
  options: RequestOptions = {},
): Promise<HttpResult> {
  const response = await fetch(new URL(path, baseUrl), {
    headers: options.headers,
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  });
  const text = await response.text();
  const body: unknown = text === '' ? undefined : JSON.parse(text);
  return { status: response.status, headers: response.headers, body };
}
