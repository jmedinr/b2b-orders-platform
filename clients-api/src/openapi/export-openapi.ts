import { generateSpecYaml } from './openapi-spec';

/** Prints the generated OpenAPI to stdout (`npm run openapi:export`). Nothing listens and nothing else is written. */
generateSpecYaml()
  .then((yaml) => process.stdout.write(yaml))
  .catch((error: unknown) => {
    const message = error instanceof Error ? error.message : String(error);
    process.stderr.write(`OpenAPI export failed: ${message}\n`);
    process.exit(1);
  });
