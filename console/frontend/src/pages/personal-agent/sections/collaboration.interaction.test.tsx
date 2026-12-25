import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import CollaborationSection from './collaboration';
import {
  approvePersonalAgentCollaboration,
  getPersonalAgentCollaborationOverview,
  type PersonalAgentCollaborationOverview,
} from '@/services/personal-agent';

vi.mock('react-i18next', () => ({
  useTranslation: () => ({ t: (key: string) => key }),
}));

vi.mock('@/services/personal-agent', () => ({
  getPersonalAgentCollaborationOverview: vi.fn(),
  approvePersonalAgentCollaboration: vi.fn(),
}));

const overview: PersonalAgentCollaborationOverview = {
  deliberations: [
    {
      id: 11,
      goal: 'Choose a database',
      taskType: 'DECISION',
      domain: 'ARCHITECTURE',
      riskLevel: 'MEDIUM',
      status: 'OPEN',
      requiredCandidates: 2,
      requiredVerifications: 1,
      candidateCount: 2,
      verifiedClaimCount: 1,
      conflictCount: 0,
      gateStatus: 'PASSED',
      gateReason: 'quality requirements satisfied',
    },
    {
      id: 12,
      goal: 'Approve a production deployment',
      taskType: 'DECISION',
      domain: 'OPERATIONS',
      riskLevel: 'HIGH',
      status: 'GATED',
      requiredCandidates: 2,
      requiredVerifications: 2,
      candidateCount: 2,
      verifiedClaimCount: 2,
      conflictCount: 0,
      gateStatus: 'HUMAN_REQUIRED',
      gateReason: 'quality satisfied; human approval required',
    },
  ],
  candidates: [
    {
      id: 21,
      deliberationId: 11,
      sourceName: 'Qwen expert',
      modelKey: 'qwen-max',
      sourceRole: 'SOLVER',
      content: 'Use PostgreSQL for transactional consistency.',
      status: 'SELECTED',
    },
    {
      id: 22,
      deliberationId: 11,
      sourceName: 'DeepSeek critic',
      modelKey: 'deepseek-v3',
      sourceRole: 'CRITIC',
      sourceTask:
        'Critique candidate #21 Qwen expert and identify rollback risks',
      content: 'Use MySQL when operational familiarity dominates.',
      status: 'IMPORTED',
    },
  ],
  verifications: [
    {
      id: 31,
      deliberationId: 11,
      candidateId: 21,
      claim: 'PostgreSQL supports the required transaction semantics',
      checkType: 'SOURCE',
      verdict: 'VERIFIED',
      targetCandidateId: 21,
      evidence: 'Official PostgreSQL documentation',
      details: 'input={topic:transactions} output=verified excerpt',
      evidenceTraceId: 'trace-official-docs-1',
    },
  ],
  modelScores: [
    {
      id: 41,
      sourceName: 'Qwen expert',
      modelKey: 'qwen-max',
      domain: 'ARCHITECTURE',
      attempts: 4,
      successes: 3,
      failures: 1,
      averageScore: 0.8,
      calibratedScore: 0.65,
      lastResult: 'POSITIVE',
    },
    {
      id: 42,
      sourceName: 'Lucky expert',
      modelKey: 'one-shot-model',
      domain: 'ARCHITECTURE',
      attempts: 1,
      successes: 1,
      failures: 0,
      averageScore: 1,
      calibratedScore: 0.6,
      lastResult: 'POSITIVE',
    },
  ],
};

describe('Personal Agent collaboration dashboard', () => {
  it('renders calibrated model scores and real candidate evidence', async () => {
    const user = userEvent.setup();
    vi.mocked(getPersonalAgentCollaborationOverview).mockResolvedValue(
      overview
    );
    render(<CollaborationSection botId={7} />);

    await waitFor(() =>
      expect(getPersonalAgentCollaborationOverview).toHaveBeenCalledWith(7)
    );
    const qwenModel = screen.getByText('qwen-max');
    const luckyModel = screen.getByText('one-shot-model');
    expect(
      qwenModel.compareDocumentPosition(luckyModel) &
        Node.DOCUMENT_POSITION_FOLLOWING
    ).toBeTruthy();
    expect(screen.getByText('65%')).toBeTruthy();

    await user.click(screen.getByText('Choose a database'));
    expect(
      screen.getByText('Use PostgreSQL for transactional consistency.')
    ).toBeTruthy();
    expect(screen.getByText('Official PostgreSQL documentation')).toBeTruthy();
    expect(screen.getByText(/Critique candidate #21 Qwen expert/)).toBeTruthy();
    expect(
      screen.getByText('input={topic:transactions} output=verified excerpt')
    ).toBeTruthy();
    expect(screen.getByText(/target candidate: #21/)).toBeTruthy();
    expect(screen.getByText(/trace: trace-official-docs-1/)).toBeTruthy();
  });

  it('requires an authenticated approval comment for high-risk results', async () => {
    const user = userEvent.setup();
    vi.mocked(getPersonalAgentCollaborationOverview).mockResolvedValue(
      overview
    );
    vi.mocked(approvePersonalAgentCollaboration).mockResolvedValue({
      ...overview.deliberations[1]!,
      approvedByUid: 'u1',
      approvalComment: 'Reviewed rollback and blast radius',
    });
    render(<CollaborationSection botId={7} />);

    await screen.findByText('Approve a production deployment');
    await user.click(screen.getByText('Approve a production deployment'));
    await user.click(
      screen.getByRole('button', {
        name: 'personalAgent.collaboration.approve',
      })
    );
    await user.type(
      screen.getByPlaceholderText(
        'personalAgent.collaboration.approvalComment'
      ),
      'Reviewed rollback and blast radius'
    );
    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', {
        name: 'personalAgent.collaboration.approve',
      })
    );

    await waitFor(() =>
      expect(approvePersonalAgentCollaboration).toHaveBeenCalledWith(
        7,
        12,
        'Reviewed rollback and blast radius'
      )
    );
  });
});
