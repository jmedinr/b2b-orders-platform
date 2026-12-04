import { NestFactory } from '@nestjs/core';
import { NestExpressApplication } from '@nestjs/platform-express';
import { DocumentBuilder, OpenAPIObject, SwaggerModule } from '@nestjs/swagger';
import { dump } from 'js-yaml';
import { APP_OPTIONS } from '../common/app-options';
import { AppModule } from '../app.module';
import {
  LOCAL_SERVER_URL,
  OPEN_SCHEMAS,
  OPENAPI_VERSION,
  SPEC_DESCRIPTION,
  SPEC_HEADER,
  SPEC_VERSION,
} from './openapi.constants';

/** Builds the OpenAPI document from the decorators of an application that is not necessarily listening. */
export function buildOpenApiDocument(
  app: NestExpressApplication,
): OpenAPIObject {
  const config = new DocumentBuilder()
    .setTitle('Clients API')
    .setVersion(SPEC_VERSION)
    .setDescription(SPEC_DESCRIPTION)
    .setOpenAPIVersion(OPENAPI_VERSION)
    .addServer(LOCAL_SERVER_URL)
    .build();
  const document = SwaggerModule.createDocument(app, config, {
    // The method name is the operationId (getClient), not Nest's ClientsController_getClient.
    operationIdFactory: (_controller, method) => method,
    autoTagControllers: false,
  });
  document.security = [];
  const schemas = document.components?.schemas ?? {};
  for (const name of OPEN_SCHEMAS) {
    const schema = schemas[name];
    if (schema && !('$ref' in schema)) {
      schema.additionalProperties = true;
    }
  }
  return document;
}

/** The specification as committed in contracts/openapi/clients-api.yaml. */
export async function generateSpecYaml(): Promise<string> {
  const app = await NestFactory.create<NestExpressApplication>(
    // Fault injection changes no documented behaviour: the contract never depends on the flag.
    AppModule.forRoot({ faultInjectionEnabled: false }),
    { ...APP_OPTIONS, logger: false },
  );
  try {
    const body = dump(buildOpenApiDocument(app), {
      lineWidth: -1,
      noRefs: true,
    });
    return SPEC_HEADER + body;
  } finally {
    await app.close();
  }
}
