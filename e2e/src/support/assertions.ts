import { expect } from '@playwright/test';
import {
  HEADER_CACHE_CONTROL,
  HEADER_CONTENT_TYPE_OPTIONS,
  HEADER_CSP,
  HEADER_POWERED_BY,
  HEADER_REFERRER_POLICY,
  HEADER_SERVER,
  SECURITY_HEADERS,
} from './constants';

/** `headers` is Playwright's APIResponse.headers(): names in lower case. */
export function expectSecurityHeaders(headers: Record<string, string>): void {
  expect(headers[HEADER_CONTENT_TYPE_OPTIONS]).toBe(SECURITY_HEADERS.nosniff);
  expect(headers[HEADER_CACHE_CONTROL]).toBe(SECURITY_HEADERS.noStore);
  expect(headers[HEADER_CSP]).toContain(SECURITY_HEADERS.frameAncestorsNone);
  expect(headers[HEADER_REFERRER_POLICY]).toBe(SECURITY_HEADERS.noReferrer);
}

/** RS-08: nothing that identifies the framework or the server software. */
export function expectNoBanners(headers: Record<string, string>): void {
  expect(headers[HEADER_SERVER]).toBeUndefined();
  expect(headers[HEADER_POWERED_BY]).toBeUndefined();
}
