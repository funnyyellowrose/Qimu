import { mkdir, writeFile, access, chmod } from 'node:fs/promises';
import { randomBytes } from 'node:crypto';
import { homedir } from 'node:os';
import { join } from 'node:path';

const root = process.env.CODE_NEST_LOCAL_DIR || join(homedir(), '.cache/code-nest-run');
await mkdir(root, { recursive: true, mode: 0o700 });
const s3 = join(root, 's3-local.json');
const app = join(root, 'application-features.yaml');
const exists = async p => access(p).then(() => true, () => false);
if (await exists(s3) || await exists(app)) {
  if (!(await exists(s3)) || !(await exists(app))) throw new Error('Local feature configuration is incomplete; preserve and inspect existing files.');
  await chmod(s3, 0o600); await chmod(app, 0o600);
  console.log('Existing local configuration retained.');
} else {
  const accessKey = randomBytes(16).toString('hex');
  const secretKey = randomBytes(32).toString('hex');
  await writeFile(s3, JSON.stringify({ identities: [{ name: 'code-nest-local', credentials: [{ accessKey, secretKey }], actions: ['Admin', 'Read', 'Write', 'List', 'Tagging'] }] }, null, 2), { mode: 0o600, flag: 'wx' });
  await writeFile(app, JSON.stringify({
    media: { enabled: true, endpoint: 'http://127.0.0.1:9000', 'access-key': accessKey, 'secret-key': secretKey },
    email: { enabled: true, 'encryption-key': randomBytes(32).toString('base64'), 'public-base-url': process.env.PUBLIC_BASE_URL || 'http://localhost:8080' },
    spring: { mail: { host: '127.0.0.1', port: 1025 } },
  }, null, 2), { mode: 0o600, flag: 'wx' });
  console.log('Local configuration created with random credentials and encryption key.');
}
console.log(JSON.stringify({ s3Config: s3, applicationConfig: app }));
