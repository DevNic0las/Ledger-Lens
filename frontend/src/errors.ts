/** RFC 9457 (application/problem+json). */
export type Problem = {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
};

export class ApiError extends Error {
  readonly status: number;
  readonly problem: Problem | null;

  constructor(status: number, problem: Problem | null) {
    const detail = problem?.detail ? `: ${problem.detail}` : '';
    super(problem?.title ?? `O backend respondeu ${status}${detail}`);
    this.name = 'ApiError';
    this.status = status;
    this.problem = problem;
  }
}
