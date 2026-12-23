import { useState } from 'react';
import {
  Alert,
  Button,
  Card,
  Descriptions,
  Form,
  Input,
  List,
  message,
  Modal,
  Select,
  Space,
  Tag,
  Typography,
} from 'antd';
import { useTranslation } from 'react-i18next';
import {
  createPersonalAgentProposal,
  reviewPersonalAgentProposal,
  type PersonalAgentPolicy,
  type PersonalAgentProposal,
} from '@/services/personal-agent';
import styles from '../index.module.scss';

type ReviewAction = 'approve' | 'reject' | 'view';

export default function EvolutionSection({
  botId,
  policy,
  proposals,
  onSaved,
}: {
  botId: number;
  policy?: PersonalAgentPolicy;
  proposals: PersonalAgentProposal[];
  onSaved: () => Promise<void>;
}) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);
  const [reviewing, setReviewing] = useState<{
    proposal: PersonalAgentProposal;
    action: ReviewAction;
  }>();
  const [form] = Form.useForm();
  const [reviewForm] = Form.useForm();

  const create = async (values: Record<string, unknown>) => {
    await createPersonalAgentProposal({ ...values, botId });
    message.success(t('personalAgent.evolution.pendingNotice'));
    setOpen(false);
    form.resetFields();
    await onSaved();
  };

  const openReview = (
    proposal: PersonalAgentProposal,
    action: ReviewAction
  ) => {
    setReviewing({ proposal, action });
  };

  const submitReview = async (values: { comment: string }) => {
    if (!reviewing || reviewing.action === 'view') return;
    await reviewPersonalAgentProposal(
      reviewing.proposal.id,
      botId,
      reviewing.action,
      values.comment
    );
    message.success(t('personalAgent.saved'));
    setReviewing(undefined);
    await onSaved();
  };

  return (
    <div className={styles.list}>
      <Alert
        type="info"
        showIcon
        message={t('personalAgent.evolution.guardTitle')}
        description={t('personalAgent.evolution.guardDescription')}
      />
      <Card
        title={`${t('personalAgent.evolution.activePolicy')} v${policy?.version ?? 0}`}
        extra={
          <Button type="primary" onClick={() => setOpen(true)}>
            {t('personalAgent.evolution.propose')}
          </Button>
        }
      >
        {policy ? (
          <Typography.Paragraph className={styles.json}>
            <code>{policy.policyJson}</code>
          </Typography.Paragraph>
        ) : (
          <Typography.Text type="secondary">
            {t('personalAgent.evolution.defaultPolicy')}
          </Typography.Text>
        )}
      </Card>
      <Card title={t('personalAgent.evolution.history')}>
        <List
          dataSource={proposals}
          renderItem={item => (
            <List.Item
              actions={[
                <Button
                  key="view"
                  type="link"
                  onClick={() => openReview(item, 'view')}
                >
                  {t('personalAgent.actions.view')}
                </Button>,
                ...(item.status === 'PENDING'
                  ? [
                      <Button
                        key="approve"
                        type="link"
                        onClick={() => openReview(item, 'approve')}
                      >
                        {t('personalAgent.actions.approve')}
                      </Button>,
                      <Button
                        key="reject"
                        type="link"
                        danger
                        onClick={() => openReview(item, 'reject')}
                      >
                        {t('personalAgent.actions.reject')}
                      </Button>,
                    ]
                  : []),
              ]}
            >
              <List.Item.Meta
                title={item.rationale}
                description={
                  <Space wrap>
                    <Tag>base v{item.basePolicyVersion}</Tag>
                    <Tag>{item.requester}</Tag>
                    {item.reviewComment && (
                      <Typography.Text type="secondary">
                        {item.reviewComment}
                      </Typography.Text>
                    )}
                  </Space>
                }
              />
              <div className={styles.cardMeta}>
                <Tag>{item.riskLevel}</Tag>
                <Tag
                  color={
                    item.status === 'PENDING'
                      ? 'gold'
                      : item.status === 'APPLIED'
                        ? 'green'
                        : 'default'
                  }
                >
                  {item.status}
                </Tag>
              </div>
            </List.Item>
          )}
        />
      </Card>
      <Modal
        open={open}
        title={t('personalAgent.evolution.propose')}
        onCancel={() => setOpen(false)}
        onOk={() => form.submit()}
        destroyOnClose
      >
        <Form
          form={form}
          layout="vertical"
          onFinish={create}
          preserve={false}
          initialValues={{ riskLevel: 'LOW' }}
        >
          <Form.Item
            name="candidatePolicyJson"
            label={t('personalAgent.evolution.policyJson')}
            rules={[{ required: true }]}
          >
            <Input.TextArea
              rows={8}
              maxLength={3000}
              showCount
              placeholder='{"decisionStyle":"evidence-first","externalActions":"confirm"}'
            />
          </Form.Item>
          <Form.Item
            name="rationale"
            label={t('personalAgent.decisions.rationale')}
            rules={[{ required: true }]}
          >
            <Input.TextArea rows={4} />
          </Form.Item>
          <Form.Item name="diffJson" label={t('personalAgent.evolution.diff')}>
            <Input.TextArea rows={4} placeholder='{"answerStyle":"shorter"}' />
          </Form.Item>
          <Form.Item
            name="evidenceJson"
            label={t('personalAgent.evolution.evidence')}
          >
            <Input.TextArea
              rows={4}
              placeholder='{"decisionIds":[1,2],"feedback":"..."}'
            />
          </Form.Item>
          <Form.Item name="riskLevel" label={t('personalAgent.decisions.risk')}>
            <Select
              options={['LOW', 'MEDIUM', 'HIGH', 'CRITICAL'].map(value => ({
                value,
              }))}
            />
          </Form.Item>
        </Form>
      </Modal>
      <Modal
        open={Boolean(reviewing)}
        title={
          reviewing?.action === 'approve'
            ? t('personalAgent.evolution.reviewApprove')
            : reviewing?.action === 'reject'
              ? t('personalAgent.evolution.reviewReject')
              : t('personalAgent.evolution.reviewDetails')
        }
        onCancel={() => setReviewing(undefined)}
        onOk={
          reviewing?.action === 'view' ? undefined : () => reviewForm.submit()
        }
        okButtonProps={{
          style: reviewing?.action === 'view' ? { display: 'none' } : undefined,
          danger: reviewing?.action === 'reject',
        }}
        cancelText={
          reviewing?.action === 'view'
            ? t('personalAgent.actions.close')
            : undefined
        }
        destroyOnClose
        width={760}
      >
        {reviewing && (
          <>
            <Descriptions bordered column={2} size="small">
              <Descriptions.Item
                label={t('personalAgent.evolution.baseVersion')}
              >
                v{reviewing.proposal.basePolicyVersion}
              </Descriptions.Item>
              <Descriptions.Item label={t('personalAgent.evolution.requester')}>
                {reviewing.proposal.requester}
              </Descriptions.Item>
              <Descriptions.Item label={t('personalAgent.decisions.risk')}>
                {reviewing.proposal.riskLevel}
              </Descriptions.Item>
              <Descriptions.Item label={t('personalAgent.goals.status')}>
                {reviewing.proposal.status}
              </Descriptions.Item>
            </Descriptions>
            <Typography.Title level={5}>
              {t('personalAgent.decisions.rationale')}
            </Typography.Title>
            <Typography.Paragraph>
              {reviewing.proposal.rationale}
            </Typography.Paragraph>
            <ProposalJson
              title={t('personalAgent.evolution.policyJson')}
              value={reviewing.proposal.candidatePolicyJson}
            />
            <ProposalJson
              title={t('personalAgent.evolution.diff')}
              value={reviewing.proposal.diffJson}
            />
            <ProposalJson
              title={t('personalAgent.evolution.evidence')}
              value={reviewing.proposal.evidenceJson}
            />
            {reviewing.action !== 'view' && (
              <Form
                form={reviewForm}
                layout="vertical"
                preserve={false}
                onFinish={submitReview}
              >
                <Form.Item
                  name="comment"
                  label={t('personalAgent.evolution.reviewComment')}
                  rules={[{ required: true, whitespace: true }]}
                >
                  <Input.TextArea rows={3} maxLength={1000} showCount />
                </Form.Item>
              </Form>
            )}
          </>
        )}
      </Modal>
    </div>
  );
}

function ProposalJson({ title, value }: { title: string; value?: string }) {
  if (!value) return null;
  return (
    <>
      <Typography.Title level={5}>{title}</Typography.Title>
      <Typography.Paragraph className={styles.json}>
        <code>{value}</code>
      </Typography.Paragraph>
    </>
  );
}
