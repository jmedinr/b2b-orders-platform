import { Controller, Get, Param, UseFilters } from '@nestjs/common';
import { ApiGetClient } from './clients.api-docs';
import { ClientNotFoundFilter } from './client-not-found.filter';
import { ClientsService } from './clients.service';
import { ClientResponseDto } from './dto/client-response.dto';
import { GetClientParamsDto } from './dto/get-client-params.dto';

/** HTTP transport only: parameters in, status codes out. Rules live in the service. */
@Controller('clients')
@UseFilters(ClientNotFoundFilter)
export class ClientsController {
  constructor(private readonly service: ClientsService) {}

  @Get(':clientId')
  @ApiGetClient()
  async getClient(
    @Param() params: GetClientParamsDto,
  ): Promise<ClientResponseDto> {
    return ClientResponseDto.from(await this.service.getById(params.clientId));
  }
}
