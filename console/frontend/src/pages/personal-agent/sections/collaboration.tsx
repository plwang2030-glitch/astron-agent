import { useEffect, useMemo, useState } from 'react';
import {
  Alert,
  Button,
  Card,
  Collapse,
  Empty,
  Input,
  Modal,
  Progress,
  Spin,
  Table,
  Tag,
  Typography,
  message,
} from 'antd';
import { useTranslation } from 'react-i18next';
import {
  approvePersonalAgentCollaboration,
  getPersonalAgentCollaborationOverview,
  type PersonalAgentCollaborationOverview,
  type PersonalAgentCollaborationRun,
  type PersonalAgentModelScore,
} from '@/services/personal-agent';
import styles from '../index.module.scss';

export default function CollaborationSection({ botId }: { botId: number }) {
  const { t } = useTranslation();
  const [data, setData] = useState<PersonalAgentCollaborationOverview>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(false);
  const [approving, setApproving] = useState<PersonalAgentCollaborationRun>();
  const [approvalComment, setApprovalComment] = useState('');

  useEffect(() => {
    let alive = true;
    setLoading(true);
    setError(false);
    getPersonalAgentCollaborationOverview(botId)
      .then(result => {
        if (alive) setData(result);
      })
      .catch(() => {
        if (alive) setError(true);
      })
      .finally(() => {
        if (alive) setLoading(false);
      });
    return () => {
      alive = false;
    };
  }, [botId]);

  const approve = async () => {
    if (!approving || !approvalComment.trim()) return;
    const approved = await approvePersonalAgentCollaboration(
      botId,
      approving.id,
      approvalComment.trim()
    );
    setData(current =>
      current
        ? {
            ...current,
            deliberations: current.deliberations.map(run =>
              run.id === approved.id ? approved : run
            ),
          }
        : current
    );
    setApproving(undefined);
    setApprovalComment('');
    message.success(t('personalAgent.collaboration.approved'));
  };

  const scoreColumns = useMemo(
    () => [
      {
        title: t('personalAgent.collaboration.expert'),
        dataIndex: 'sourceName',
        key: 'sourceName',
      },
      {
        title: t('personalAgent.collaboration.model'),
        dataIndex: 'modelKey',
        key: 'modelKey',
      },
      {
        title: t('personalAgent.collaboration.domain'),
        dataIndex: 'domain',
        key: 'domain',
      },
      {
        title: t('personalAgent.collaboration.attempts'),
        dataIndex: 'attempts',
        key: 'attempts',
      },
      {
        title: t('personalAgent.collaboration.score'),
        key: 'averageScore',
        render: (_: unknown, row: PersonalAgentModelScore) => (
          <Progress
            percent={Math.round(
              Number(row.calibratedScore ?? row.averageScore ?? 0) * 100
            )}
            size="small"
            status="normal"
          />
        ),
      },
      {
        title: t('personalAgent.collaboration.lastResult'),
        dataIndex: 'lastResult',
        key: 'lastResult',
        render: (value?: string) => value && <Tag>{value}</Tag>,
      },
    ],
    [t]
  );

  if (loading) return <Spin />;
  if (error)
    return (
      <Alert type="error" showIcon message={t('personalAgent.loadError')} />
    );
  if (!data) return <Empty />;

  return (
    <div className={styles.list}>
      <Alert
        type="info"
        showIcon
        message={t('personalAgent.collaboration.title')}
        description={t('personalAgent.collaboration.description')}
      />
      <Card title={t('personalAgent.collaboration.modelRanking')}>
        <Table
          rowKey="id"
          pagination={false}
          dataSource={data.modelScores}
          columns={scoreColumns}
          locale={{ emptyText: t('personalAgent.collaboration.noScores') }}
        />
      </Card>
      <Card title={t('personalAgent.collaboration.recentRuns')}>
        {data.deliberations.length === 0 ? (
          <Empty description={t('personalAgent.collaboration.noRuns')} />
        ) : (
          <Collapse
            items={data.deliberations.map(run => {
              const candidates = data.candidates.filter(
                candidate => candidate.deliberationId === run.id
              );
              const checks = data.verifications.filter(
                check => check.deliberationId === run.id
              );
              return {
                key: run.id,
                label: (
                  <span>
                    {run.goal}{' '}
                    <Tag color={riskColor(run.riskLevel)}>{run.riskLevel}</Tag>
                    <Tag color={gateColor(run.gateStatus)}>
                      {run.gateStatus}
                    </Tag>
                  </span>
                ),
                children: (
                  <div className={styles.list}>
                    <Typography.Text type="secondary">
                      {run.taskType} · {run.domain} ·{' '}
                      {t('personalAgent.collaboration.requirement')}{' '}
                      {run.candidateCount}/{run.requiredCandidates}{' '}
                      {t('personalAgent.collaboration.candidates')},{' '}
                      {run.verifiedClaimCount}/{run.requiredVerifications}{' '}
                      {t('personalAgent.collaboration.verifications')}
                    </Typography.Text>
                    {run.gateReason && (
                      <Alert type="warning" message={run.gateReason} />
                    )}
                    {run.gateStatus === 'HUMAN_REQUIRED' &&
                      !run.approvedByUid && (
                        <Alert
                          type="warning"
                          showIcon
                          message={t(
                            'personalAgent.collaboration.humanApprovalRequired'
                          )}
                          action={
                            <Button
                              type="primary"
                              onClick={() => setApproving(run)}
                            >
                              {t('personalAgent.collaboration.approve')}
                            </Button>
                          }
                        />
                      )}
                    {run.approvedByUid && (
                      <Alert
                        type="success"
                        showIcon
                        message={t('personalAgent.collaboration.approvedBy', {
                          uid: run.approvedByUid,
                        })}
                        description={run.approvalComment}
                      />
                    )}
                    {candidates.map(candidate => (
                      <Card
                        key={candidate.id}
                        size="small"
                        title={`${candidate.sourceName} · ${candidate.modelKey || '-'}`}
                        extra={
                          <>
                            {candidate.sourceRole && (
                              <Tag>{candidate.sourceRole}</Tag>
                            )}
                            <Tag>{candidate.status}</Tag>
                          </>
                        }
                      >
                        {candidate.sourceTask && (
                          <Typography.Paragraph type="secondary">
                            {t('personalAgent.collaboration.assignedTask')}:{' '}
                            {candidate.sourceTask}
                          </Typography.Paragraph>
                        )}
                        <Typography.Paragraph className={styles.json}>
                          {candidate.content}
                        </Typography.Paragraph>
                      </Card>
                    ))}
                    {checks.map(check => (
                      <Alert
                        key={check.id}
                        type={
                          check.verdict === 'CONFLICT'
                            ? 'error'
                            : check.verdict === 'VERIFIED'
                              ? 'success'
                              : 'warning'
                        }
                        showIcon
                        message={`${check.checkType} · ${check.verdict}: ${check.claim}`}
                        description={
                          <div>
                            <div>{check.evidence || check.source}</div>
                            {check.details && <div>{check.details}</div>}
                            {check.targetCandidateId && (
                              <Typography.Text type="secondary">
                                target candidate: #
                                {check.targetCandidateId}{' '}
                              </Typography.Text>
                            )}
                            {check.evidenceTraceId && (
                              <Typography.Text type="secondary">
                                trace: {check.evidenceTraceId}
                              </Typography.Text>
                            )}
                          </div>
                        }
                      />
                    ))}
                  </div>
                ),
              };
            })}
          />
        )}
      </Card>
      <Modal
        open={Boolean(approving)}
        title={t('personalAgent.collaboration.approvalTitle')}
        okText={t('personalAgent.collaboration.approve')}
        onCancel={() => {
          setApproving(undefined);
          setApprovalComment('');
        }}
        onOk={approve}
        okButtonProps={{ disabled: !approvalComment.trim() }}
        destroyOnClose
      >
        <Alert
          type="warning"
          showIcon
          message={approving?.goal}
          description={t('personalAgent.collaboration.approvalWarning')}
          style={{ marginBottom: 16 }}
        />
        <Input.TextArea
          value={approvalComment}
          onChange={event => setApprovalComment(event.target.value)}
          rows={4}
          maxLength={1000}
          showCount
          placeholder={t('personalAgent.collaboration.approvalComment')}
        />
      </Modal>
    </div>
  );
}

function riskColor(risk: string): string {
  if (risk === 'CRITICAL' || risk === 'HIGH') return 'red';
  if (risk === 'MEDIUM') return 'gold';
  return 'green';
}

function gateColor(status: string): string {
  if (status === 'PASSED') return 'green';
  if (status === 'HUMAN_REQUIRED') return 'gold';
  if (status === 'BLOCKED') return 'red';
  return 'default';
}
