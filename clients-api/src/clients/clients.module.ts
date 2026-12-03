import { Module } from '@nestjs/common';
import { ClientsController } from './clients.controller';
import { CLIENTS_REPOSITORY } from './clients.repository';
import { ClientsService } from './clients.service';
import { InMemoryClientsRepository } from './in-memory-clients.repository';

@Module({
  controllers: [ClientsController],
  providers: [
    ClientsService,
    // Swapping the seed for a database only changes this provider.
    { provide: CLIENTS_REPOSITORY, useClass: InMemoryClientsRepository },
  ],
})
export class ClientsModule {}
