import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const rootDir = path.resolve(__dirname, '..');

const version = process.argv[2] || '2.0.0';
const notes = process.argv[3] || 'Otium Scanner Pure Kotlin Release';
const repo = process.env.GITHUB_REPOSITORY || 'XRTM8/Otium-Scanner';
const tag = `v${version.replace(/^v/, '')}`;

function sha256File(filePath) {
  const fileBuffer = fs.readFileSync(filePath);
  return crypto.createHash('sha256').update(fileBuffer).digest('hex');
}

const releaseDir = path.join(rootDir, 'app', 'build', 'outputs', 'apk', 'release');
const distDir = path.join(rootDir, 'dist');
if (!fs.existsSync(distDir)) {
  fs.mkdirSync(distDir, { recursive: true });
}

const apkSrc = path.join(releaseDir, 'app-release.apk');
const apkTarget = path.join(distDir, `Otium-Scanner_${version}.apk`);

if (fs.existsSync(apkSrc)) {
  fs.copyFileSync(apkSrc, apkTarget);
}

if (!fs.existsSync(apkTarget)) {
  console.error('Missing generated release APK in releaseDir or distDir!');
  process.exit(1);
}

const apkSha = sha256File(apkTarget);
const apkSize = fs.statSync(apkTarget).size;
fs.writeFileSync(`${apkTarget}.sha256`, `${apkSha}  Otium-Scanner_${version}.apk\n`);

const manifest = {
  version: version.replace(/^v/, ''),
  notes: notes,
  pub_date: new Date().toISOString(),
  assets: {
    androidUniversal: {
      name: `Otium-Scanner_${version}.apk`,
      url: `https://github.com/${repo}/releases/download/${tag}/Otium-Scanner_${version}.apk`,
      sha256: apkSha,
      size: apkSize
    }
  }
};

const latestJsonPath = path.join(distDir, 'latest.json');
fs.writeFileSync(latestJsonPath, JSON.stringify(manifest, null, 2), 'utf8');
console.log(`Generated manifest at ${latestJsonPath}:`);
console.log(JSON.stringify(manifest, null, 2));
