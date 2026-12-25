import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const workspace = readFileSync(
  resolve(root, 'src/pages/personal-agent/index.tsx'),
  'utf8'
);
const profile = readFileSync(
  resolve(root, 'src/pages/personal-agent/sections/profile.tsx'),
  'utf8'
);
const evolution = readFileSync(
  resolve(root, 'src/pages/personal-agent/sections/evolution.tsx'),
  'utf8'
);
const service = readFileSync(
  resolve(root, 'src/services/personal-agent.ts'),
  'utf8'
);

function includes(source, text, message) {
  if (!source.includes(text)) throw new Error(message);
}

includes(
  workspace,
  'overviewRequestRef.current',
  'bot switching must gate stale overview responses'
);
includes(
  workspace,
  'selectedBotIdRef.current === target',
  'overview responses must match the currently selected bot'
);
includes(
  profile,
  'name="revision"',
  'profile saves must submit the optimistic-lock revision'
);
includes(
  profile,
  'erasePersonalAgentData',
  'profile workspace must expose permanent personal-data erasure'
);
includes(
  evolution,
  'reviewing.proposal.evidenceJson',
  'evolution review must show proposal evidence before approval'
);
includes(
  evolution,
  'reviewing.proposal.diffJson',
  'evolution review must show the proposed diff'
);
includes(
  evolution,
  'rules={[{ required: true, whitespace: true }]}',
  'approval and rejection must require a review comment'
);
includes(
  service,
  "'/personal-agent/data'",
  'frontend API must call the scoped personal-data erasure endpoint'
);
