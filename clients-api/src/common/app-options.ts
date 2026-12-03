import { NestApplicationOptions } from '@nestjs/common';

/**
 * Options of the real application and of the e2e tests. The service is GET-only and accepts no body, so the
 * body parser is off: nothing reads, buffers or parses what a client sends.
 */
export const APP_OPTIONS: NestApplicationOptions = { bodyParser: false };
