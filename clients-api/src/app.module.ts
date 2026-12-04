import { DynamicModule, Module } from '@nestjs/common';
import { APP_INTERCEPTOR } from '@nestjs/core';
import { ClientsModule } from './clients/clients.module';
import type { AppConfig } from './common/types';
import { FaultInjectionInterceptor } from './faults/fault-injection.interceptor';
import { HealthModule } from './health/health.module';

@Module({})
export class AppModule {
  /** The fault interceptor is only part of the application when explicitly enabled. */
  static forRoot(
    config: Pick<AppConfig, 'faultInjectionEnabled'>,
  ): DynamicModule {
    return {
      module: AppModule,
      imports: [HealthModule, ClientsModule],
      providers: config.faultInjectionEnabled
        ? [{ provide: APP_INTERCEPTOR, useClass: FaultInjectionInterceptor }]
        : [],
    };
  }
}
