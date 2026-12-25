import { useState } from 'react';
import {
  Button,
  Card,
  DatePicker,
  Form,
  Input,
  InputNumber,
  List,
  message,
  Modal,
  Select,
  Tag,
} from 'antd';
import dayjs, { Dayjs } from 'dayjs';
import { useTranslation } from 'react-i18next';
import {
  createPersonalAgentWorkItem,
  updatePersonalAgentWorkItem,
  type PersonalAgentWorkItem,
  type SaveWorkItemInput,
} from '@/services/personal-agent';
import styles from '../index.module.scss';

type FormValue = Omit<SaveWorkItemInput, 'botId' | 'dueAt'> & { dueAt?: Dayjs };
export default function GoalsSection({
  botId,
  items,
  onSaved,
}: {
  botId: number;
  items: PersonalAgentWorkItem[];
  onSaved: () => Promise<void>;
}) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);
  const [editing, setEditing] = useState<PersonalAgentWorkItem>();
  const [form] = Form.useForm<FormValue>();
  const show = (item?: PersonalAgentWorkItem) => {
    setEditing(item);
    form.setFieldsValue(
      item
        ? { ...item, dueAt: item.dueAt ? dayjs(item.dueAt) : undefined }
        : { itemType: 'GOAL', status: 'ACTIVE', priority: 3 }
    );
    setOpen(true);
  };
  const save = async (value: FormValue) => {
    const payload: SaveWorkItemInput = {
      ...value,
      botId,
      dueAt: value.dueAt?.format('YYYY-MM-DDTHH:mm:ss'),
    };
    if (editing) await updatePersonalAgentWorkItem(editing.id, payload);
    else await createPersonalAgentWorkItem(payload);
    message.success(t('personalAgent.saved'));
    setOpen(false);
    await onSaved();
  };
  return (
    <>
      <Card
        title={t('personalAgent.goals.title')}
        extra={
          <Button type="primary" onClick={() => show()}>
            {t('personalAgent.actions.add')}
          </Button>
        }
      >
        {items.length === 0 ? (
          <List />
        ) : (
          <List
            className={styles.list}
            dataSource={items}
            renderItem={item => (
              <List.Item
                actions={[
                  <Button key="edit" type="link" onClick={() => show(item)}>
                    {t('personalAgent.actions.edit')}
                  </Button>,
                ]}
              >
                <List.Item.Meta
                  title={item.title}
                  description={item.description || item.successCriteria}
                />
                <div className={styles.cardMeta}>
                  <Tag>{item.itemType}</Tag>
                  <Tag color={item.status === 'ACTIVE' ? 'green' : 'default'}>
                    {item.status}
                  </Tag>
                  <Tag>P{item.priority}</Tag>
                </div>
              </List.Item>
            )}
          />
        )}
      </Card>
      <Modal
        open={open}
        title={
          editing
            ? t('personalAgent.goals.edit')
            : t('personalAgent.goals.create')
        }
        onCancel={() => setOpen(false)}
        onOk={() => form.submit()}
        destroyOnClose
      >
        <Form form={form} layout="vertical" onFinish={save} preserve={false}>
          <Form.Item
            name="itemType"
            label={t('personalAgent.goals.type')}
            rules={[{ required: true }]}
          >
            <Select options={[{ value: 'GOAL' }, { value: 'TASK' }]} />
          </Form.Item>
          <Form.Item name="parentId" label={t('personalAgent.goals.parent')}>
            <Select
              allowClear
              options={items
                .filter(x => x.itemType === 'GOAL')
                .map(x => ({ value: x.id, label: x.title }))}
            />
          </Form.Item>
          <Form.Item
            name="title"
            label={t('personalAgent.goals.name')}
            rules={[{ required: true }]}
          >
            <Input maxLength={255} />
          </Form.Item>
          <Form.Item
            name="description"
            label={t('personalAgent.goals.description')}
          >
            <Input.TextArea rows={3} />
          </Form.Item>
          <Form.Item
            name="successCriteria"
            label={t('personalAgent.goals.success')}
          >
            <Input.TextArea rows={2} />
          </Form.Item>
          <Form.Item name="status" label={t('personalAgent.goals.status')}>
            <Select
              options={['ACTIVE', 'PAUSED', 'COMPLETED', 'CANCELLED'].map(
                value => ({ value })
              )}
            />
          </Form.Item>
          <Form.Item name="priority" label={t('personalAgent.goals.priority')}>
            <InputNumber min={1} max={5} />
          </Form.Item>
          <Form.Item name="dueAt" label={t('personalAgent.goals.due')}>
            <DatePicker showTime style={{ width: '100%' }} />
          </Form.Item>
        </Form>
      </Modal>
    </>
  );
}
