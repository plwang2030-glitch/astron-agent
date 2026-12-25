export const buildDebugSessionTitle = (session: {
  title?: string | null;
}): string => {
  return session.title?.trim() || '未命名调试会话';
};
