import { REQUEST_TIMEOUT_MS } from './constants';

export interface HttpResult {
  status: number;
  headers: Headers;
  body: unknown;
}

export interface RequestOptions {
  headers?: Record<string, string>;
}

function parseBody(text: string, status: number, path: string): unknown {
  if (text === '') return undefined;
  try {
    return JSON.parse(text) as unknown;
  } catch {
    throw new Error(
      `GET ${path}: status ${status} with a body that is not JSON`,
    );
  }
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
  const body = parseBody(await response.text(), response.status, path);
  return { status: response.status, headers: response.headers, body };
}
