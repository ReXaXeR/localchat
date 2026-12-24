export function mediaDownloadUrl(mxc) {
  const match = /^mxc:\/\/([^/]+)\/(.+)$/.exec(mxc || "");
  if (!match) throw new Error("Некорректный адрес вложения");
  return `/_matrix/client/v1/media/download/${encodeURIComponent(match[1])}/${encodeURIComponent(match[2])}`;
}
