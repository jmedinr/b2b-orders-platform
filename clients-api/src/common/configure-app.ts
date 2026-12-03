import { ValidationError, ValidationPipe } from '@nestjs/common';
import { NestExpressApplication } from '@nestjs/platform-express';
import { applyHttpHardening } from './http-hardening';
import { accessLogMiddleware } from './access-log.middleware';
import { correlationMiddleware } from './correlation.middleware';
import { InvalidParameterError } from './problem';
import { ProblemExceptionFilter } from './problem-exception.filter';
import { createRateLimitMiddleware } from './rate-limit.middleware';

/**
 * Whole HTTP pipeline, shared by the real bootstrap and the e2e tests so both run the same wiring:
 * hardening, correlation, access log, validation (400 INVALID_PARAMETER) and the problem+json error filter.
 */
export function configureApp(
  app: NestExpressApplication,
  rateLimitPerSecond?: number,
): void {
  applyHttpHardening(app);
  app.use(correlationMiddleware);
  app.use(accessLogMiddleware);
  if (rateLimitPerSecond !== undefined) {
    app.use(createRateLimitMiddleware(rateLimitPerSecond));
  }
  app.useGlobalPipes(
    new ValidationPipe({
      whitelist: true,
      forbidNonWhitelisted: true,
      transform: true,
      // Never attach the rejected value or the validated object to the error.
      validationError: { target: false, value: false },
      exceptionFactory: (errors) =>
        new InvalidParameterError(describeValidationErrors(errors)),
    }),
  );
  app.useGlobalFilters(new ProblemExceptionFilter());
}

/** Names which parameter failed, never the rule it broke or the rejected value. */
function describeValidationErrors(errors: ValidationError[]): string {
  const names = errors.map((error) => `path.${error.property}`);
  return `${names.join(', ')} is invalid`;
}
