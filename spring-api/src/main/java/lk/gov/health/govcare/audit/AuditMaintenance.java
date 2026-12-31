package lk.gov.health.govcare.audit;

import lk.gov.health.govcare.common.SqlSupport;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;
import java.util.Map;

@Component
@EnableScheduling
public class AuditMaintenance {
    private final SqlSupport sql;
    private final AuditService audit;
    public AuditMaintenance(SqlSupport sql, AuditService audit) { this.sql=sql; this.audit=audit; }

    @Scheduled(fixedDelay=60000)
    public void expire() {
        run("expire_sessions","""
          update login_activities set logout_status='timed_out',logout_time=expires_at,
          session_duration_seconds=greatest(0,extract(epoch from expires_at-login_time)::int)
          where logout_status='active' and expires_at<=now() and logout_time is null
          """);
    }
    @Scheduled(fixedDelay=300000,initialDelay=30000)
    public void deadlines() {
        run("mortuary_reminders","""
            with due as (
                update mortuary_tasks t set reminded_at=now()
                from mortuary_cases c where t.case_id=c.id and t.completed_at is null and t.due_at<now()
                and t.reminded_at is null and (select reminders from mortuary_routing r
                where r.hospital_id=c.hospital_id order by revision desc limit 1)
                returning c.hospital_id,t.owner_id,t.owner_role,t.requester
            )
            insert into notifications(hospital_id,target_user_id,target_role,title,message,module,priority,action_url,status,created_by)
            select hospital_id,owner_id,case when owner_id is null then owner_role::user_role end,'Task reminder',
            'Review your assigned work.','mortuary','routine','/mortuary?tab=tasks&queue=overdue','active',requester from due
            """);
        run("check_deadlines","""
            insert into audit_logs(hospital_id,department_id,ward_id,module,action,entity_type,entity_id)
            select t.hospital_id,t.department_id,t.ward_id,'workflow_monitor',
                case when t.escalated then 'task_escalated' else 'task_overdue' end,t.kind,t.id
            from (select * from monitor_work union all select * from mortuary_work) t where (t.overdue or t.escalated) and not exists (
                select 1 from audit_logs e where e.module='workflow_monitor' and e.entity_id=t.id
                and e.action=case when t.escalated then 'task_escalated' else 'task_overdue' end)
            limit 1000 on conflict do nothing
            """);
    }

    @Scheduled(fixedDelay=3600000)
    public void archive() {
        run("archive_history","""
          insert into audit_archive select (jsonb_populate_record(null::audit_logs,
            to_jsonb(a)||jsonb_build_object('before_state',audit_safe(a.before_state),'after_state',audit_safe(a.after_state)))).*,now()
          from audit_logs a join audit_policy p on p.archive_days is not null
          where a.created_at<now()-make_interval(days=>p.archive_days)
          and not exists(select 1 from audit_archive z where z.id=a.id)
          order by a.created_at limit 10000 on conflict do nothing
          """);
    }
    private void run(String action,String query) {
        try {
            if(sql.update(query,Map.of())>0)
                audit.write(null,null,"system",action,"job",null,null,null,"success",null);
        } catch(RuntimeException ex) {
            audit.write(null,null,"system",action,"job",null,null,null,"failed","Maintenance job failed");
            throw ex;
        }
    }
}
