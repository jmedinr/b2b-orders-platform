import { NestFactory } from '@nestjs/core';
import { NestExpressApplication } from '@nestjs/platform-express';
import { DocumentBuilder, OpenAPIObject, SwaggerModule } from '@nestjs/swagger';
import { dump } from 'js-yaml';
import { APP_OPTIONS } from '../common/app-options';
import { AppModule } from '../app.module';
import { SERVICE_NAME } from '../config';

/** Marks the exported file as generated, so nobody edits it by hand (ADR-003). */
export const SPEC_HEADER =
  `# GENERATED from the ${SERVICE_NAME} code (NestJS decorators) by \`./run.sh openapi\`. Do not edit by hand:\n` +
  '# change the code and export again. CI fails if this file differs from the code (ADR-003).\n';

const SPEC_VERSION = '1.0.0';
const OPENAPI_VERSION = '3.1.0';
const LOCAL_SERVER_URL = 'http://localhost:8082';
const SPEC_DESCRIPTION = [
  'Distributor identity and commercial/fiscal profile. Owner: clients-api team.',
  'Tax identifiers, addresses, contacts and credit data are internal and are never part of this contract.',
  '',
  'Compatibility: additive, optional fields keep v1. Incompatible changes ship as /v2 in parallel',
  '(expand and contract). Consumers must ignore unknown fields.',
  '',
  'No authentication between internal services in the local environment (assumption S14).',
  'Production: mTLS / service mesh identity. Declared explicitly (`security: []`) so it is a decision, not an omission.',
  '',
].join('\n');

/** Consumers must ignore unknown fields: NestJS has no class-level option for it, so it is set here. */
const OPEN_SCHEMAS = ['Client', 'Problem'] as const;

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
