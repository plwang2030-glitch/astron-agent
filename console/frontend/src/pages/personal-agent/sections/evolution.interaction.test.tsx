import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import EvolutionSection from './evolution';
import { reviewPersonalAgentProposal } from '@/services/personal-agent';

vi.mock('react-i18next', () => ({
  useTranslation: () => ({ t: (key: string) => key }),
}));

vi.mock('@/services/personal-agent', () => ({
  createPersonalAgentProposal: vi.fn(),
  reviewPersonalAgentProposal: vi.fn().mockResolvedValue({}),
}));

const proposal = {
  id: 11,
  basePolicyVersion: 3,
  candidatePolicyJson: '{"answerStyle":"concise"}',
  diffJson: '{"answerStyle":"shorter"}',
  evidenceJson: '{"decisionIds":[1,2]}',
  rationale: 'Two reviewed decisions improved',
  riskLevel: 'LOW',
  status: 'PENDING',
  requester: 'AGENT',
};

describe('Personal Agent evolution review', () => {
  beforeEach(() => vi.clearAllMocks());

  it('shows evidence before approval and submits the review comment', async () => {
    const user = userEvent.setup();
    const onSaved = vi.fn().mockResolvedValue(undefined);
    render(
      <EvolutionSection botId={7} proposals={[proposal]} onSaved={onSaved} />
    );

    await user.click(
      screen.getByRole('button', { name: 'personalAgent.actions.view' })
    );
    expect(screen.getByText(proposal.diffJson)).toBeTruthy();
    expect(screen.getByText(proposal.evidenceJson)).toBeTruthy();
    expect(screen.getByText('v3')).toBeTruthy();
    await user.click(
      screen.getByRole('button', { name: 'personalAgent.actions.close' })
    );

    await user.click(
      screen.getByRole('button', { name: 'personalAgent.actions.approve' })
    );
    await user.type(
      screen.getByLabelText('personalAgent.evolution.reviewComment'),
      'Evidence checked against decisions 1 and 2'
    );
    await user.click(screen.getByRole('button', { name: 'OK' }));

    await waitFor(() =>
      expect(reviewPersonalAgentProposal).toHaveBeenCalledWith(
        11,
        7,
        'approve',
        'Evidence checked against decisions 1 and 2'
      )
    );
    expect(onSaved).toHaveBeenCalledOnce();
  });
});
