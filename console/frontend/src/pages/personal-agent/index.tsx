import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Alert,
  Button,
  Card,
  Empty,
  Select,
  Spin,
  Tabs,
  Typography,
  message,
} from 'antd';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import {
  activatePersonalAgent,
  getPersonalAgentOverview,
  listPersonalAgentBots,
  type PersonalAgentBot,
  type PersonalAgentOverview,
} from '@/services/personal-agent';
import TodaySection from './sections/today';
import ProfileSection from './sections/profile';
import GoalsSection from './sections/goals';
import DecisionsSection from './sections/decisions';
import EvolutionSection from './sections/evolution';
import CollaborationSection from './sections/collaboration';
import styles from './index.module.scss';

const sections = [
  'today',
  'profile',
  'goals',
  'decisions',
  'collaboration',
  'evolution',
] as const;
type Section = (typeof sections)[number];

export default function PersonalAgentWorkspace() {
  const { t } = useTranslation();
  const location = useLocation();
  const navigate = useNavigate();
  const section = location.pathname.split('/').filter(Boolean)[1] as
    | Section
    | undefined;
  const queryBotId =
    Number(new URLSearchParams(location.search).get('botId')) || undefined;
  const [bots, setBots] = useState<PersonalAgentBot[]>([]);
  const [botId, setBotId] = useState<number | undefined>(queryBotId);
  const [data, setData] = useState<PersonalAgentOverview>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const selectedBotIdRef = useRef<number | undefined>(queryBotId);
  const overviewRequestRef = useRef(0);

  const selectedBot = bots.find(bot => bot.botId === botId);
  const validSection = sections.includes(section as Section)
    ? (section as Section)
    : 'today';

  const selectBotId = useCallback((next?: number) => {
    selectedBotIdRef.current = next;
    setBotId(next);
  }, []);

  const loadOverview = useCallback(
    async (target?: number, enabled = true) => {
      const request = ++overviewRequestRef.current;
      if (!target || !enabled) {
        if (request === overviewRequestRef.current) {
          setData(undefined);
          setLoading(false);
        }
        return;
      }
      setLoading(true);
      setError('');
      try {
        const overview = await getPersonalAgentOverview(target);
        if (
          request === overviewRequestRef.current &&
          selectedBotIdRef.current === target
        ) {
          setData(overview);
        }
      } catch {
        if (
          request === overviewRequestRef.current &&
          selectedBotIdRef.current === target
        ) {
          setError(t('personalAgent.loadError'));
        }
      } finally {
        if (
          request === overviewRequestRef.current &&
          selectedBotIdRef.current === target
        ) {
          setLoading(false);
        }
      }
    },
    [t]
  );

  useEffect(() => {
    let alive = true;
    setLoading(true);
    listPersonalAgentBots()
      .then(result => {
        if (!alive) return;
        setBots(result);
        const next =
          queryBotId && result.some(bot => bot.botId === queryBotId)
            ? queryBotId
            : (result.find(bot => bot.enabled)?.botId ?? result[0]?.botId);
        selectBotId(next);
        const enabled = Boolean(
          next && result.find(bot => bot.botId === next)?.enabled
        );
        void loadOverview(next, enabled);
      })
      .catch(() => {
        if (alive) {
          setError(t('personalAgent.loadError'));
          setLoading(false);
        }
      });
    return () => {
      alive = false;
      overviewRequestRef.current += 1;
    };
  }, []);

  useEffect(() => {
    if (!botId) return;
    const params = new URLSearchParams(location.search);
    if (params.get('botId') !== String(botId)) {
      params.set('botId', String(botId));
      navigate(
        {
          pathname: `/personal-agent/${validSection}`,
          search: params.toString(),
        },
        { replace: true }
      );
    }
  }, [botId, location.search, navigate, validSection]);

  const refresh = useCallback(async () => {
    const target = selectedBotIdRef.current;
    const enabled = bots.find(bot => bot.botId === target)?.enabled ?? false;
    await loadOverview(target, enabled);
  }, [bots, loadOverview]);

  const activate = async () => {
    const target = selectedBotIdRef.current;
    if (!target) return;
    await activatePersonalAgent(target);
    if (selectedBotIdRef.current !== target) return;
    message.success(t('personalAgent.activated'));
    const result = await listPersonalAgentBots();
    if (selectedBotIdRef.current !== target) return;
    setBots(result);
    await loadOverview(target, true);
  };

  const tabs = useMemo(
    () => sections.map(key => ({ key, label: t(`personalAgent.tabs.${key}`) })),
    [t]
  );
  const changeSection = (next: string) =>
    navigate({ pathname: `/personal-agent/${next}`, search: location.search });
  const changeBot = (next: number) => {
    selectBotId(next);
    setData(undefined);
    const enabled = bots.find(item => item.botId === next)?.enabled ?? false;
    void loadOverview(next, enabled);
  };

  if (section && !sections.includes(section))
    return <Navigate to={`/personal-agent/today${location.search}`} replace />;

  let content = null;
  if (data && botId) {
    if (validSection === 'today') content = <TodaySection data={data} />;
    if (validSection === 'profile')
      content = (
        <ProfileSection
          botId={botId}
          profile={data.profile}
          onSaved={refresh}
        />
      );
    if (validSection === 'goals')
      content = (
        <GoalsSection botId={botId} items={data.workItems} onSaved={refresh} />
      );
    if (validSection === 'decisions')
      content = (
        <DecisionsSection
          botId={botId}
          decisions={data.decisions}
          outcomes={data.outcomes}
          onSaved={refresh}
        />
      );
    if (validSection === 'collaboration')
      content = <CollaborationSection botId={botId} />;
    if (validSection === 'evolution')
      content = (
        <EvolutionSection
          botId={botId}
          policy={data.activePolicy}
          proposals={data.proposals}
          onSaved={refresh}
        />
      );
  }

  return (
    <div className={styles.page}>
      <div className={styles.body}>
        <div className={styles.header}>
          <div>
            <h1 className={styles.title}>{t('personalAgent.title')}</h1>
            <p className={styles.description}>
              {t('personalAgent.description')}
            </p>
          </div>
          <div className={styles.actions}>
            <Select
              value={botId}
              onChange={changeBot}
              style={{ minWidth: 220 }}
              placeholder={t('personalAgent.selectAgent')}
              options={bots.map(bot => ({
                value: bot.botId,
                label: `${bot.name}${bot.enabled ? '' : ` (${t('personalAgent.inactive')})`}`,
              }))}
            />
            {selectedBot?.enabled && (
              <Button onClick={() => navigate(`/chat/${botId}`)}>
                {t('personalAgent.actions.chat')}
              </Button>
            )}
          </div>
        </div>
        {error && (
          <Alert
            type="error"
            showIcon
            message={error}
            style={{ marginBottom: 16 }}
          />
        )}
        <Spin spinning={loading}>
          {bots.length === 0 && !loading ? (
            <Card>
              <Empty description={t('personalAgent.noAgents')}>
                <Button type="primary" onClick={() => navigate('/space/agent')}>
                  {t('personalAgent.actions.createAgent')}
                </Button>
              </Empty>
            </Card>
          ) : null}
          {selectedBot && !selectedBot.enabled ? (
            <Card>
              <Empty description={t('personalAgent.activationDescription')}>
                <Button type="primary" onClick={activate}>
                  {t('personalAgent.actions.activate')}
                </Button>
              </Empty>
            </Card>
          ) : null}
          {selectedBot?.enabled ? (
            <>
              <Tabs
                activeKey={validSection}
                items={tabs}
                onChange={changeSection}
              />
              <div className={styles.panel}>
                {content ?? (
                  <Typography.Text type="secondary">
                    {t('personalAgent.loading')}
                  </Typography.Text>
                )}
              </div>
            </>
          ) : null}
        </Spin>
      </div>
    </div>
  );
}
