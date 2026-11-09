/**
 * 等專案所有文件處理完成（時間軸沒有執行中或等待中的階段），每 30 秒印一次各文件目前階段。
 * 用法：node scripts/demo/wait-done.mjs <專案 id> [逾時分鐘，預設 90]
 */
import { base } from './lib.mjs';

const [projectId, minutes = '90'] = process.argv.slice(2);
const until = Date.now() + Number(minutes) * 60_000;
const ACTIVE = ['RUNNING', 'QUEUED', 'WAITING', 'PENDING'];

while (Date.now() < until) {
  const docs = await (await fetch(`${base}/api/v1/projects/${projectId}/documents`)).json();
  let busy = 0;
  const lines = [];
  for (const d of docs) {
    const stages = await (await fetch(`${base}/api/v1/documents/${d.documentId}/timeline`)).json();
    const now = stages.find((s) => s.status === 'RUNNING') ?? stages.find((s) => ACTIVE.includes(s.status));
    const failed = stages.filter((s) => s.status === 'FAILED').map((s) => s.label);
    if (now) busy++;
    lines.push(`${d.sourceName.slice(0, 32)}：${now ? `${now.label} ${now.status}` : '完成'}${failed.length ? `（失敗：${failed.join('、')}）` : ''}`);
  }
  console.log(`[${new Date().toLocaleTimeString()}] ${lines.join(' ｜ ')}`);
  if (!busy) {
    console.log('全部處理完成');
    process.exit(0);
  }
  await new Promise((r) => setTimeout(r, 30_000));
}
console.log('逾時');
process.exit(1);
