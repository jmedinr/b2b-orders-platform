import { HEALTH_STATUS_UP } from './health-response.dto';
import { HealthController } from './health.controller';

describe('HealthController', () => {
  it('reports the service as UP', () => {
    expect(new HealthController().check()).toEqual({
      status: HEALTH_STATUS_UP,
    });
  });
});
