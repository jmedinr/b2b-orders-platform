import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { generateSpecYaml, SPEC_HEADER } from './openapi-spec';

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

describe('committed OpenAPI', () => {
  it('is exactly what the code generates (run ./run.sh openapi and review the diff)', async () => {
    const generated = await generateSpecYaml();

    expect(readFileSync(COMMITTED_SPEC, 'utf8')).toBe(generated);
  });

  it('carries the generated-file header', async () => {
    expect((await generateSpecYaml()).startsWith(SPEC_HEADER)).toBe(true);
  });
});
