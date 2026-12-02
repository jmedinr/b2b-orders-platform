import { ArgumentsHost, Catch, ExceptionFilter, Logger } from '@nestjs/common';
import type { Request, Response } from 'express';
import { correlationIdOf } from './correlation.middleware';
import { HTTP_INTERNAL_SERVER_ERROR } from './http';
import { PROBLEM_KINDS } from './problem';
import { toProblemDraft } from './problem-mapper';
import { sendProblem } from './problem-response';

/** Single place where failures become responses: always application/problem+json, never a stack trace. */
@Catch()
export class ProblemExceptionFilter implements ExceptionFilter {
  private readonly logger = new Logger(ProblemExceptionFilter.name);

  catch(exception: unknown, host: ArgumentsHost): void {
    const http = host.switchToHttp();
    const req = http.getRequest<Request>();
    const res = http.getResponse<Response>();
    const draft = toProblemDraft(exception);

    const status = draft.status ?? PROBLEM_KINDS[draft.code].status;
    if (status >= HTTP_INTERNAL_SERVER_ERROR) {
      this.logCause(exception, res);
    }
    if (res.headersSent) {
      res.end();
      return;
    }
    sendProblem(draft, req, res);
  }

  private logCause(exception: unknown, res: Response): void {
    const cause = exception instanceof Error ? exception : undefined;
    this.logger.error(
      {
        message: 'request failed',
        event: 'request_failed',
        correlationId: correlationIdOf(res),
        errorName: cause?.name ?? typeof exception,
        errorMessage: cause?.message,
      },
      cause?.stack,
    );
  }
}
