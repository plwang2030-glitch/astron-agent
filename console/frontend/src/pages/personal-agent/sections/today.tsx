import { Card, Empty, List, Statistic, Tag } from 'antd';
import { useTranslation } from 'react-i18next';
import type { PersonalAgentOverview } from '@/services/personal-agent';
import styles from '../index.module.scss';

export default function TodaySection({
  data,
}: {
  data: PersonalAgentOverview;
}) {
  const { t } = useTranslation();
  const active = data.workItems.filter(item => item.status === 'ACTIVE');
  const pending = data.proposals.filter(item => item.status === 'PENDING');
  const openDecisions = data.decisions.filter(item => item.status !== 'CLOSED');
  return (
    <div className={styles.list}>
      <div className={styles.grid}>
        <Card>
          <Statistic
            title={t('personalAgent.today.activeWork')}
            value={active.length}
          />
        </Card>
        <Card>
          <Statistic
            title={t('personalAgent.today.openDecisions')}
            value={openDecisions.length}
          />
        </Card>
        <Card>
          <Statistic
            title={t('personalAgent.today.pendingEvolution')}
            value={pending.length}
          />
        </Card>
        <Card>
          <Statistic
            title={t('personalAgent.today.policyVersion')}
            value={data.activePolicy?.version ?? 0}
          />
        </Card>
      </div>
      <Card title={t('personalAgent.today.focus')}>
        {active.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} />
        ) : (
          <List
            dataSource={active.slice(0, 8)}
            renderItem={item => (
              <List.Item>
                <List.Item.Meta
                  title={item.title}
                  description={item.description}
                />
                <Tag color={item.itemType === 'GOAL' ? 'purple' : 'blue'}>
                  {item.itemType}
                </Tag>
              </List.Item>
            )}
          />
        )}
      </Card>
    </div>
  );
}
