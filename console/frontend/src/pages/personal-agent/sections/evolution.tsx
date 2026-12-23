import { useState } from 'react';
import {
  Alert,
  Button,
  Card,
  Form,
  Input,
  List,
  message,
  Modal,
  Popconfirm,
  Select,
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
  const [form] = Form.useForm();
  const create = async (values: Record<string, unknown>) => {
    await createPersonalAgentProposal({ ...values, botId });
    message.success(t('personalAgent.evolution.pendingNotice'));
    setOpen(false);
    form.resetFields();
    await onSaved();
  };
  const review = async (id: number, action: 'approve' | 'reject') => {
    await reviewPersonalAgentProposal(id, botId, action);
    message.success(t('personalAgent.saved'));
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
              actions={
                item.status === 'PENDING'
                  ? [
                      <Popconfirm
                        key="approve"
                        title={t('personalAgent.evolution.confirmApprove')}
                        onConfirm={() => review(item.id, 'approve')}
                      >
                        <Button type="link">
                          {t('personalAgent.actions.approve')}
                        </Button>
                      </Popconfirm>,
                      <Button
                        key="reject"
                        type="link"
                        danger
                        onClick={() => review(item.id, 'reject')}
                      >
                        {t('personalAgent.actions.reject')}
                      </Button>,
                    ]
                  : []
              }
            >
              <List.Item.Meta
                title={item.rationale}
                description={
                  <Typography.Paragraph className={styles.json}>
                    <code>{item.candidatePolicyJson}</code>
                  </Typography.Paragraph>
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
    </div>
  );
}
