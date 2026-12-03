import { LoggerService } from '@nestjs/common';
import { BOOTSTRAP_CONTEXT } from '../common/constants';
import type { AppConfig } from '../common/types';
import {
  FAULT_INVALID_PARAMETER_ID,
  FAULT_RATE_LIMITED_ID,
} from './faults.constants';

/** The fault ids make the API fail on purpose: it must be impossible to enable them unnoticed. */
export function warnIfFaultInjectionEnabled(
  config: Pick<AppConfig, 'faultInjectionEnabled'>,
  logger: LoggerService,
): void {
  if (config.faultInjectionEnabled) {
    logger.warn(
      `FAULT INJECTION ENABLED: client ids ${FAULT_RATE_LIMITED_ID} and ${FAULT_INVALID_PARAMETER_ID} simulate failures. Never enable it in production`,
      BOOTSTRAP_CONTEXT,
    );
  }
}
