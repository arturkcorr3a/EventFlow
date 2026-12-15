/**
 * Where to go after login: the page where it started, if it is a path of the SPA other than the
 * login pages themselves; the catalog otherwise.
 */
export function safeReturnPath(returnTo: unknown): string {
  if (
    typeof returnTo !== 'string' ||
    !returnTo.startsWith('/') ||
    returnTo.startsWith('//') ||
    returnTo.startsWith('/login') ||
    returnTo.startsWith('/auth/')
  ) {
    return '/'
  }
  return returnTo
}
