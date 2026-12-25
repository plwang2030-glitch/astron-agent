import { useEffect } from 'react';
import {
  Alert,
  Button,
  Card,
  Divider,
  Form,
  Input,
  message,
  Popconfirm,
} from 'antd';
import { useTranslation } from 'react-i18next';
import {
  erasePersonalAgentData,
  savePersonalAgentProfile,
  type PersonalAgentProfile,
} from '@/services/personal-agent';

export default function ProfileSection({
  botId,
  profile,
  onSaved,
}: {
  botId: number;
  profile?: PersonalAgentProfile;
  onSaved: () => Promise<void>;
}) {
  const { t } = useTranslation();
  const [form] = Form.useForm();
  useEffect(() => {
    form.resetFields();
    form.setFieldsValue(profile ?? {});
  }, [botId, form, profile]);
  const save = async (values: Partial<PersonalAgentProfile>) => {
    await savePersonalAgentProfile({ ...values, botId });
    message.success(t('personalAgent.saved'));
    await onSaved();
  };
  const erase = async () => {
    await erasePersonalAgentData(botId);
    message.success(t('personalAgent.profile.erased'));
    await onSaved();
  };
  return (
    <Card title={t('personalAgent.profile.title')}>
      <Form form={form} layout="vertical" onFinish={save}>
        <Form.Item name="revision" hidden>
          <Input />
        </Form.Item>
        <Form.Item
          name="preferredName"
          label={t('personalAgent.profile.preferredName')}
        >
          <Input maxLength={128} />
        </Form.Item>
        <Form.Item name="timezone" label={t('personalAgent.profile.timezone')}>
          <Input placeholder="Asia/Shanghai" maxLength={64} />
        </Form.Item>
        <Form.Item name="locale" label={t('personalAgent.profile.locale')}>
          <Input placeholder="zh-CN" maxLength={32} />
        </Form.Item>
        <Form.Item
          name="communicationStyle"
          label={t('personalAgent.profile.communicationStyle')}
        >
          <Input.TextArea rows={3} maxLength={1000} showCount />
        </Form.Item>
        <Form.Item
          name="valuesJson"
          label={t('personalAgent.profile.values')}
          tooltip={t('personalAgent.jsonHint')}
        >
          <Input.TextArea rows={4} placeholder='["健康","家人","成长"]' />
        </Form.Item>
        <Form.Item
          name="preferencesJson"
          label={t('personalAgent.profile.preferences')}
          tooltip={t('personalAgent.jsonHint')}
        >
          <Input.TextArea rows={5} placeholder='{"answerStyle":"concise"}' />
        </Form.Item>
        <Form.Item
          name="constraintsJson"
          label={t('personalAgent.profile.constraints')}
          tooltip={t('personalAgent.jsonHint')}
        >
          <Input.TextArea
            rows={5}
            placeholder='{"externalActions":"confirm"}'
          />
        </Form.Item>
        <Form.Item
          name="reviewCadence"
          label={t('personalAgent.profile.reviewCadence')}
        >
          <Input placeholder="WEEKLY" maxLength={32} />
        </Form.Item>
        <Button type="primary" htmlType="submit">
          {t('personalAgent.actions.save')}
        </Button>
      </Form>
      <Divider />
      <Alert
        type="warning"
        showIcon
        message={t('personalAgent.profile.eraseTitle')}
        description={t('personalAgent.profile.eraseDescription')}
        action={
          <Popconfirm
            title={t('personalAgent.profile.eraseConfirm')}
            onConfirm={erase}
          >
            <Button danger>{t('personalAgent.profile.eraseAction')}</Button>
          </Popconfirm>
        }
      />
    </Card>
  );
}
