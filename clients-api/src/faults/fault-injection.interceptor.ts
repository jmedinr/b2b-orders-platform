import {
  CallHandler,
  ExecutionContext,
  Injectable,
  Logger,
  NestInterceptor,
} from '@nestjs/common';
import type { Request, Response } from 'express';
import { Observable, throwError } from 'rxjs';
import { correlationIdOf } from '../common/correlation.middleware';
import { faultFor } from './faults';

/**
 * Answers the fault ids before the request reaches validation and the controller. Registered only when fault
 * injection is enabled (AppModule.forRoot). It is a global interceptor, but it only acts on routes that have a
 * `:clientId` path parameter; every other route and every other client id goes through untouched.
 */
@Injectable()
export class FaultInjectionInterceptor implements NestInterceptor {
  private readonly logger = new Logger(FaultInjectionInterceptor.name);

  intercept(context: ExecutionContext, next: CallHandler): Observable<unknown> {
    const http = context.switchToHttp();
    const clientId = http.getRequest<Request>().params['clientId'];
    const fault = faultFor(clientId);
    if (!fault) {
      return next.handle();
    }
    this.logger.warn({
      message: 'fault injected',
      event: 'fault_injected',
      clientId,
      correlationId: correlationIdOf(http.getResponse<Response>()),
    });
    return throwError(() => fault);
  }
}
