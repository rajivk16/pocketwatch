// The release this site describes: written by scripts/release.sh into release.json and committed with it, so the
// site build needs nothing outside site/. Before the first release the file holds no sums and the page links to
// SHA256SUMS in the release instead.
import data from './release.json';

export interface Sum {
  file: string;
  sha256: string;
}

const hex64 = /^[0-9a-f]{64}$/;
const valid = (s: Sum) => hex64.test(s.sha256) && /^[\w.-]+$/.test(s.file);

export const release = {
  version: /^\d+\.\d+\.\d+$/.test(data.version) ? data.version : null,
  apkCert: hex64.test(data.apkCert) ? data.apkCert : null,
  sums: (data.sums as Sum[]).filter(valid),
};
