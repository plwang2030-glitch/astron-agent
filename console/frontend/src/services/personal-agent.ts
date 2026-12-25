import http from '@/utils/http';

export interface PersonalAgentBot {
  botId: number;
  name: string;
  avatar?: string;
  enabled: boolean;
}

export interface PersonalAgentProfile {
  id?: number;
  botId: number;
  preferredName?: string;
  locale?: string;
  timezone?: string;
  communicationStyle?: string;
  valuesJson?: string;
  preferencesJson?: string;
  constraintsJson?: string;
  reviewCadence?: string;
  revision?: number;
  updateTime?: string;
}

export type WorkItemType = 'GOAL' | 'TASK';
export type WorkItemStatus = 'ACTIVE' | 'PAUSED' | 'COMPLETED' | 'CANCELLED';

export interface PersonalAgentWorkItem {
  id: number;
  botId: number;
  parentId?: number;
  itemType: WorkItemType;
  title: string;
  description?: string;
  successCriteria?: string;
  status: WorkItemStatus;
  priority: number;
  dueAt?: string;
  source: string;
  updateTime?: string;
}

export interface PersonalAgentDecision {
  id: number;
  botId: number;
  workItemId?: number;
  question: string;
  recommendation: string;
  chosenOption?: string;
  rationale?: string;
  evidenceJson?: string;
  confidence?: number;
  riskLevel: string;
  status: string;
  followUpAt?: string;
  source: string;
  createTime?: string;
}

export interface PersonalAgentOutcome {
  id: number;
  decisionId: number;
  result: string;
  actualOutcome: string;
  rating?: number;
  evaluatedAt?: string;
}

export interface PersonalAgentPolicy {
  id: number;
  version: number;
  policyJson: string;
  rationale?: string;
  status: string;
  createTime?: string;
}

export interface PersonalAgentProposal {
  id: number;
  basePolicyVersion: number;
  candidatePolicyJson: string;
  diffJson?: string;
  evidenceJson?: string;
  rationale: string;
  riskLevel: string;
  status: string;
  requester: string;
  reviewComment?: string;
  createTime?: string;
}

export interface PersonalAgentOverview {
  profile?: PersonalAgentProfile;
  workItems: PersonalAgentWorkItem[];
  decisions: PersonalAgentDecision[];
  outcomes: PersonalAgentOutcome[];
  activePolicy?: PersonalAgentPolicy;
  proposals: PersonalAgentProposal[];
}

export interface PersonalAgentCollaborationRun {
  id: number;
  goal: string;
  taskType: string;
  domain: string;
  riskLevel: string;
  status: string;
  requiredCandidates: number;
  requiredVerifications: number;
  candidateCount: number;
  verifiedClaimCount: number;
  conflictCount: number;
  gateStatus: string;
  gateReason?: string;
  selectedCandidateId?: number;
  decisionId?: number;
  approvedByUid?: string;
  approvalComment?: string;
  approvedAt?: string;
  createTime?: string;
}

export interface PersonalAgentCandidate {
  id: number;
  deliberationId: number;
  sourceBotId?: number;
  sourceName: string;
  modelKey?: string;
  sourceRole?: string;
  sourceTask?: string;
  content: string;
  status: string;
  latencyMs?: number;
}

export interface PersonalAgentVerification {
  id: number;
  deliberationId: number;
  candidateId?: number;
  targetCandidateId?: number;
  claim: string;
  checkType: string;
  verdict: string;
  evidence?: string;
  source?: string;
  evidenceTraceId?: string;
  details?: string;
}

export interface PersonalAgentModelScore {
  id: number;
  sourceBotId?: number;
  sourceName: string;
  modelKey: string;
  domain: string;
  attempts: number;
  successes: number;
  failures: number;
  averageScore: number;
  calibratedScore?: number;
  lastResult?: string;
}

export interface PersonalAgentCollaborationOverview {
  deliberations: PersonalAgentCollaborationRun[];
  candidates: PersonalAgentCandidate[];
  verifications: PersonalAgentVerification[];
  modelScores: PersonalAgentModelScore[];
}

export interface SaveWorkItemInput {
  botId: number;
  parentId?: number;
  itemType: WorkItemType;
  title: string;
  description?: string;
  successCriteria?: string;
  status?: WorkItemStatus;
  priority?: number;
  dueAt?: string;
}

export const listPersonalAgentBots = (): Promise<PersonalAgentBot[]> =>
  http.get('/personal-agent/bots');

export const activatePersonalAgent = (
  botId: number
): Promise<PersonalAgentBot> =>
  http.post(`/personal-agent/bots/${botId}/activate`);

export const getPersonalAgentOverview = (
  botId: number
): Promise<PersonalAgentOverview> =>
  http.get('/personal-agent/overview', { params: { botId } });

export const getPersonalAgentCollaborationOverview = (
  botId: number
): Promise<PersonalAgentCollaborationOverview> =>
  http.get('/personal-agent/collaboration/overview', { params: { botId } });

export const approvePersonalAgentCollaboration = (
  botId: number,
  deliberationId: number,
  comment: string
): Promise<PersonalAgentCollaborationRun> =>
  http.post(
    `/personal-agent/collaboration/${deliberationId}/approve`,
    { comment },
    { params: { botId } }
  );

export const savePersonalAgentProfile = (
  profile: Partial<PersonalAgentProfile> & { botId: number }
): Promise<PersonalAgentProfile> =>
  http.put('/personal-agent/profile', profile);

export const erasePersonalAgentData = (botId: number): Promise<number> =>
  http.delete('/personal-agent/data', { params: { botId } });

export const createPersonalAgentWorkItem = (
  item: SaveWorkItemInput
): Promise<PersonalAgentWorkItem> =>
  http.post('/personal-agent/work-items', item);

export const updatePersonalAgentWorkItem = (
  id: number,
  item: SaveWorkItemInput
): Promise<PersonalAgentWorkItem> =>
  http.put(`/personal-agent/work-items/${id}`, item);

export const recordPersonalAgentDecision = (
  decision: Record<string, unknown> & { botId: number }
): Promise<PersonalAgentDecision> =>
  http.post('/personal-agent/decisions', decision);

export const recordPersonalAgentOutcome = (
  decisionId: number,
  outcome: Record<string, unknown> & { botId: number }
): Promise<PersonalAgentOutcome> =>
  http.post(`/personal-agent/decisions/${decisionId}/outcome`, outcome);

export const createPersonalAgentProposal = (
  proposal: Record<string, unknown> & { botId: number }
): Promise<PersonalAgentProposal> =>
  http.post('/personal-agent/proposals', proposal);

export const reviewPersonalAgentProposal = (
  proposalId: number,
  botId: number,
  action: 'approve' | 'reject',
  comment?: string
): Promise<PersonalAgentProposal | PersonalAgentPolicy> =>
  http.post(
    `/personal-agent/proposals/${proposalId}/${action}`,
    { comment },
    { params: { botId } }
  );
