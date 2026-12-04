import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { load } from 'js-yaml';
import { generateSpecYaml } from './openapi-spec';
import { SPEC_HEADER } from './openapi.constants';

/** contracts/ sits next to clients-api in the repository (and next to /src in the test container). */
const COMMITTED_SPEC = resolve(
  __dirname,
  '..',
  '..',
  '..',
  'contracts',
  'openapi',
  'clients-api.yaml',
);

const SHARED_PROBLEM = resolve(
  __dirname,
  '..',
  '..',
  '..',
  'contracts',
  'openapi',
  'common',
  'problem.yaml',
);

describe('committed OpenAPI', () => {
  it('is exactly what the code generates (run ./run.sh openapi and review the diff)', async () => {
    const generated = await generateSpecYaml();

    expect(readFileSync(COMMITTED_SPEC, 'utf8')).toBe(generated);
  });

  it('carries the generated-file header', async () => {
    expect((await generateSpecYaml()).startsWith(SPEC_HEADER)).toBe(true);
  });

  it('declares the same Problem fields as the shared standard (common/problem.yaml)', async () => {
    interface Schema {
      required: string[];
      properties: Record<string, { type?: string; format?: string }>;
    }
    const problemOf = (yaml: string): Schema =>
      (load(yaml) as { components: { schemas: { Problem: Schema } } })
        .components.schemas.Problem;
    const generated = problemOf(await generateSpecYaml());
    const shared = problemOf(readFileSync(SHARED_PROBLEM, 'utf8'));
    const shape = (schema: Schema) => ({
      required: [...schema.required].sort(),
      properties: Object.fromEntries(
        Object.entries(schema.properties)
          .sort(([a], [b]) => a.localeCompare(b))
          .map(([name, p]) => [name, { type: p.type, format: p.format }]),
      ),
    });

    expect(shape(generated)).toEqual(shape(shared));
  });
});
