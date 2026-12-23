import { useState } from 'react';
import {
  Button,
  Card,
  Form,
  Input,
  InputNumber,
  List,
  message,
  Modal,
  Select,
  Tag,
} from 'antd';
import { useTranslation } from 'react-i18next';
import {
  recordPersonalAgentDecision,
  recordPersonalAgentOutcome,
  type PersonalAgentDecision,
  type PersonalAgentOutcome,
} from '@/services/personal-agent';
import styles from '../index.module.scss';

export default function DecisionsSection({
  botId,
  decisions,
  outcomes,
  onSaved,
}: {
  botId: number;
  decisions: PersonalAgentDecision[];
  outcomes: PersonalAgentOutcome[];
  onSaved: () => Promise<void>;
}) {
  const { t } = useTranslation();
  const [decisionOpen, setDecisionOpen] = useState(false);
  const [outcomeDecision, setOutcomeDecision] =
    useState<PersonalAgentDecision>();
  const [decisionForm] = Form.useForm();
  const [outcomeForm] = Form.useForm();
  const saveDecision = async (values: Record<string, unknown>) => {
    await recordPersonalAgentDecision({ ...values, botId });
    message.success(t('personalAgent.saved'));
    setDecisionOpen(false);
    decisionForm.resetFields();
    await onSaved();
  };
  const saveOutcome = async (values: Record<string, unknown>) => {
    if (!outcomeDecision) return;
    await recordPersonalAgentOutcome(outcomeDecision.id, {
      ...values,
      botId,
    });
    message.success(t('personalAgent.saved'));
    setOutcomeDecision(undefined);
    outcomeForm.resetFields();
    await onSaved();
  };
  const outcomeIds = new Set(outcomes.map(x => x.decisionId));
  return (
    <>
      <Card
        title={t('personalAgent.decisions.title')}
        extra={
          <Button type="primary" onClick={() => setDecisionOpen(true)}>
            {t('personalAgent.decisions.record')}
          </Button>
        }
      >
        <List
          dataSource={decisions}
          renderItem={item => (
            <List.Item
              actions={
                !outcomeIds.has(item.id)
                  ? [
                      <Button
                        key="outcome"
                        type="link"
                        onClick={() => setOutcomeDecision(item)}
                      >
                        {t('personalAgent.decisions.outcome')}
                      </Button>,
                    ]
                  : []
              }
            >
              <List.Item.Meta
                title={item.question}
                description={
                  <>
                    <div>{item.recommendation}</div>
                    {item.rationale && <div>{item.rationale}</div>}
                  </>
                }
              />
              <div className={styles.cardMeta}>
                <Tag
                  color={
                    item.riskLevel === 'HIGH' || item.riskLevel === 'CRITICAL'
                      ? 'red'
                      : 'blue'
                  }
                >
                  {item.riskLevel}
                </Tag>
                <Tag>{item.status}</Tag>
              </div>
            </List.Item>
          )}
        />
      </Card>
      <Modal
        open={decisionOpen}
        title={t('personalAgent.decisions.record')}
        onCancel={() => setDecisionOpen(false)}
        onOk={() => decisionForm.submit()}
        destroyOnClose
      >
        <Form
          form={decisionForm}
          layout="vertical"
          onFinish={saveDecision}
          preserve={false}
          initialValues={{ riskLevel: 'LOW', status: 'OPEN' }}
        >
          <Form.Item
            name="question"
            label={t('personalAgent.decisions.question')}
            rules={[{ required: true }]}
          >
            <Input.TextArea rows={2} />
          </Form.Item>
          <Form.Item
            name="recommendation"
            label={t('personalAgent.decisions.recommendation')}
            rules={[{ required: true }]}
          >
            <Input.TextArea rows={4} />
          </Form.Item>
          <Form.Item
            name="chosenOption"
            label={t('personalAgent.decisions.choice')}
          >
            <Input.TextArea rows={2} />
          </Form.Item>
          <Form.Item
            name="rationale"
            label={t('personalAgent.decisions.rationale')}
          >
            <Input.TextArea rows={3} />
          </Form.Item>
          <Form.Item
            name="confidence"
            label={t('personalAgent.decisions.confidence')}
          >
            <InputNumber min={0} max={1} step={0.05} />
          </Form.Item>
          <Form.Item name="riskLevel" label={t('personalAgent.decisions.risk')}>
            <Select
              options={['LOW', 'MEDIUM', 'HIGH', 'CRITICAL'].map(value => ({
                value,
              }))}
            />
          </Form.Item>
          <Form.Item name="status" label={t('personalAgent.goals.status')}>
            <Select
              options={['OPEN', 'CHOSEN', 'CLOSED'].map(value => ({ value }))}
            />
          </Form.Item>
        </Form>
      </Modal>
      <Modal
        open={Boolean(outcomeDecision)}
        title={t('personalAgent.decisions.outcome')}
        onCancel={() => setOutcomeDecision(undefined)}
        onOk={() => outcomeForm.submit()}
        destroyOnClose
      >
        <Form
          form={outcomeForm}
          layout="vertical"
          onFinish={saveOutcome}
          preserve={false}
          initialValues={{ result: 'MIXED' }}
        >
          <Form.Item
            name="result"
            label={t('personalAgent.decisions.result')}
            rules={[{ required: true }]}
          >
            <Select
              options={['POSITIVE', 'MIXED', 'NEGATIVE', 'UNKNOWN'].map(
                value => ({ value })
              )}
            />
          </Form.Item>
          <Form.Item
            name="actualOutcome"
            label={t('personalAgent.decisions.actual')}
            rules={[{ required: true }]}
          >
            <Input.TextArea rows={4} />
          </Form.Item>
          <Form.Item name="rating" label={t('personalAgent.decisions.rating')}>
            <InputNumber min={1} max={5} />
          </Form.Item>
        </Form>
      </Modal>
    </>
  );
}
