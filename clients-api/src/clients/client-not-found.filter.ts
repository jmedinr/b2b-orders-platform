import { ArgumentsHost, Catch, ExceptionFilter } from '@nestjs/common';
import type { Request, Response } from 'express';
import { ProblemCode } from '../common/problem';
import { sendProblem } from '../common/problem-response';
import { ClientNotFoundError } from './client.errors';

/**
 * Business not-found of this module. Scoped to the controller so the shared filter stays unaware of the
 * domain. The id is safe to echo: it already passed the path validation (letters, digits, hyphen, underscore).
 */
@Catch(ClientNotFoundError)
export class ClientNotFoundFilter implements ExceptionFilter {
  catch(exception: ClientNotFoundError, host: ArgumentsHost): void {
    const http = host.switchToHttp();
    sendProblem(
      { code: ProblemCode.ClientNotFound, detail: exception.message },
      http.getRequest<Request>(),
      http.getResponse<Response>(),
    );
  }
}
