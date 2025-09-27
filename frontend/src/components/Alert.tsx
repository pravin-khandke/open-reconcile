/** The one live region for server and validation messages. Always rendered so screen readers announce changes. */
export function Alert({ message }: { message: string | null | undefined }) {
  return <div role="alert" aria-live="assertive" className="errors">{message}</div>;
}

/** A polite status line for success messages. */
export function Status({ message }: { message: string | null | undefined }) {
  return <div role="status" aria-live="polite" className="notice">{message}</div>;
}
