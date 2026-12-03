import type { Request, Response } from 'express';
import { correlationIdOf } from './correlation.middleware';
import { UNSAFE_PATH_CHARACTER } from './constants';
import { PROBLEM_CONTENT_TYPE } from './http';
import { PROBLEM_KINDS, PROBLEM_TYPE_PREFIX } from './problem';
import type { Problem, ProblemDraft } from './types';

/** urn:b2b-orders:problem:<kebab-code>, e.g. CLIENT_NOT_FOUND -> client-not-found. */
function problemType(code: string): string {
  return PROBLEM_TYPE_PREFIX + code.toLowerCase().replaceAll('_', '-');
}

/** The request path with every character outside the URL-safe set percent-encoded, whatever the client sent. */
export function safeInstance(originalUrl: string): string {
  const path = originalUrl.split('?', 1)[0] ?? '';
  return path.replace(UNSAFE_PATH_CHARACTER, encodeURIComponent);
}

/** Completes a draft with what only the request knows. */
export function buildProblem(
  draft: ProblemDraft,
  req: Request,
  res: Response,
): Problem {
  const kind = PROBLEM_KINDS[draft.code];
  return {
    type: problemType(draft.code),
    title: draft.title ?? kind.title,
    status: draft.status ?? kind.status,
    detail: draft.detail,
    // Never the decoded path, and never raw characters either: see safeInstance.
    instance: safeInstance(req.originalUrl),
    code: draft.code,
    correlationId: correlationIdOf(res),
    timestamp: new Date().toISOString(),
  };
}

/** Writes the draft as application/problem+json. */
export function sendProblem(
  draft: ProblemDraft,
  req: Request,
  res: Response,
): void {
  const problem = buildProblem(draft, req, res);
  for (const [name, value] of Object.entries(draft.headers ?? {})) {
    res.setHeader(name, value);
  }
  res.status(problem.status).type(PROBLEM_CONTENT_TYPE).json(problem);
}
