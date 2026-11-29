package com.iceeboot.framework.service.agent.memory;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.entity.agent.*;
import com.iceeboot.framework.enums.agent.MemoryScope;
import com.iceeboot.framework.mapper.agent.*;
import com.iceeboot.framework.model.agent.PublishedAgent;
import com.iceeboot.framework.model.agent.memory.MemoryData.*;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.MemoryView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class MemoryChangeService {
    private final AgentMemoryMapper mapper;
    private final AgentMemoryJobMapper jobs;
    private final MemorySettingsService settings;
    private final MemoryProfileService profiles;
    private final AgentJsonCodec json;
    private final AgentSecrets secrets;

    boolean enqueue(PublishedAgent release, String user, String session, String run, Source source,
                    List<Target> initial, Map<MemoryScope, Set<String>> handled, Map<MemoryScope, Integer> writes) {
        if (initial.isEmpty() || MemoryCommand.optsOut(source.text()) || jobs.exists(run) != 0) return false;
        var job = new MemoryJobDO();
        job.setSourceAgentId(release.agent().id());
        job.setSourceUserId(user);
        job.setSourceSessionId(session);
        job.setSourceRunId(run);
        job.setSourceReleaseId(release.releaseId());
        var remaining = new ArrayList<Target>();
        for (var target : initial) {
            var scope = target.rule().scope();
            var fields = new LinkedHashSet<>(target.writable());
            fields.removeAll(handled.getOrDefault(scope, Set.of()));
            if (fields.isEmpty() || !current(job, target)) continue;
            var profile = profiles.ensure(scope, job.getSourceAgentId(), user);
            var row = mapper.lockProfile(profile.getId());
            long expected = Math.max(1, target.revision()) + writes.getOrDefault(scope, 0);
            if (row.getForgetEpoch() != target.forgetEpoch() || !"ACTIVE".equals(row.getStatus())
                    || (target.profileId() != 0 && target.profileId() != row.getId())) continue;
            if (row.getRevision() != expected) {
                if (target.rule().reviewRequired()) continue;
                var document = profiles.document(row);
                fields.removeIf(field -> document.forgotten().contains(field)
                        || document.fieldRevisions().getOrDefault(field, 0L) > target.revision());
                if (fields.isEmpty()) continue;
            }
            remaining.add(new Target(target.rule(), row.getId(), row.getRevision(), row.getForgetEpoch(), fields,
                    target.grantRevision(), target.policyRevision()));
        }
        if (remaining.isEmpty() || jobs.exists(run) != 0) return false;
        job.setPolicySnapshotCiphertext(profiles.encrypt(remaining));
        job.setRequestCiphertext(profiles.encrypt(new Source(source.messageId(), source.text(), true)));
        jobs.insert(job, "MODEL_TURN", "PENDING");
        return true;
    }

    List<Target> targets(MemoryJobDO job) {
        return json.list(secrets.decrypt(job.getPolicySnapshotCiphertext()), Target.class);
    }

    Source source(MemoryJobDO job) {
        return json.read(secrets.decrypt(job.getRequestCiphertext()), Source.class);
    }

    Map<String, String> knownValues(MemoryJobDO job, Target target) {
        var scope = target.rule().scope();
        var row = profiles.find(scope, job.getSourceAgentId(), job.getSourceUserId());
        if (!matches(row, target)) return Map.of();
        var document = profiles.document(row);
        var values = new LinkedHashMap<>(document.values());
        values.keySet().removeIf(field -> document.expired(field, System.currentTimeMillis()));
        values.keySet().retainAll(target.writable());
        if (scope == MemoryScope.USER)
            values.keySet().retainAll(settings.grant(job.getSourceUserId(), job.getSourceAgentId()).readFields());
        return values;
    }

    boolean current(MemoryJobDO job, Target target) {
        var rule = settings.rule(target.rule().scope(), job.getSourceAgentId());
        if (!rule.enabled() || rule.revision() != target.policyRevision()) return false;
        if (rule.scope() != MemoryScope.USER) return true;
        var grant = settings.grant(job.getSourceUserId(), job.getSourceAgentId());
        return grant.revision() == target.grantRevision() && grant.writeFields().containsAll(target.writable());
    }

    private boolean authorizedAtWrite(MemoryJobDO job, Target target) {
        var scope = target.rule().scope();
        Long policyRevision = mapper.lockPolicy(scope.name(), scope.policyAgent(job.getSourceAgentId()));
        if (!Objects.equals(policyRevision, target.policyRevision())) return false;
        if (scope == MemoryScope.USER) {
            Long grantRevision = mapper.lockGrant(job.getSourceUserId(), job.getSourceAgentId());
            if (!Objects.equals(grantRevision, target.grantRevision())) return false;
        }
        return current(job, target);
    }

    /** 在同一事务中检查租约、锁定画像、写入候选和标记任务完成。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void complete(long jobId, long epoch, Extraction result) {
        MemoryJobDO job = jobs.locked(jobId, epoch);
        if (job == null) return;
        Source source = source(job);
        for (Target target : targets(job)) {
            var row = mapper.lockProfile(target.profileId());
            boolean mergeFields = source.background() && !target.rule().reviewRequired() && row != null
                    && "ACTIVE".equals(row.getStatus()) && row.getForgetEpoch() == target.forgetEpoch();
            if ((!matches(row, target) && !mergeFields) || !authorizedAtWrite(job, target)) continue;
            Document doc = profiles.document(row);
            var values = new LinkedHashMap<String, String>();
            var evidence = new LinkedHashMap<String, Evidence>();
            for (Suggestion item : result.updates()) {
                if (!eligible(item, target, source, doc)
                        || (mergeFields && doc.fieldRevisions().getOrDefault(item.field(), 0L) > target.revision())) continue;
                values.put(item.field(), item.value());
                evidence.put(item.field(), evidence(item, target, source, job.getSourceSessionId()));
            }
            if (values.isEmpty()) continue;
            var change = profiles.change(row, jobId, profiles.encrypt(values), profiles.encrypt(evidence));
            mapper.insertChange(change, "MODEL", "");
            if (!target.rule().reviewRequired()) {
                doc.values().putAll(values);
                doc.evidence().putAll(evidence);
                profiles.write(row, doc, false, change, "");
            }
        }
        jobs.finish(jobId, epoch, "SUCCEEDED", 0, "");
    }

    // 调用方持有事务，与旧任务和人工审核使用相同的锁顺序。
    String applyToolUpdate(long agent, String user, String session, String release, String run,
                           Target target, Source source, Suggestion update) {
        var job = new MemoryJobDO();
        var key = json.json(List.of(run, update.scope(), update.field(), update.value()));
        job.setSourceRunId(UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString());
        job.setSourceAgentId(agent);
        job.setSourceUserId(user);
        job.setSourceSessionId(session);
        job.setSourceReleaseId(release);
        var row = mapper.lockProfile(target.profileId());
        if (!matches(row, target) || !authorizedAtWrite(job, target))
            throw new IceeBootException(ResponseMessage.Agent.MEMORY_CHANGED);
        if (jobs.exists(job.getSourceRunId()) != 0) return "该修改已处理";
        Document doc = profiles.document(row);
        if (!eligible(update, target, source, doc))
            throw new IceeBootException(ResponseMessage.Agent.MEMORY_VALUE_INVALID);
        job.setPolicySnapshotCiphertext(profiles.encrypt(List.of(target)));
        job.setRequestCiphertext(profiles.encrypt(source));
        jobs.insert(job, "MODEL_TURN", "SUCCEEDED");
        var evidence = evidence(update, target, source, session);
        var change = profiles.change(row, job.getId(), profiles.encrypt(Map.of(update.field(), update.value())),
                profiles.encrypt(Map.of(update.field(), evidence)));
        mapper.insertChange(change, "MODEL", user);
        if (target.rule().reviewRequired()) return "已提交审核，尚未生效";
        doc.values().put(update.field(), update.value());
        doc.evidence().put(update.field(), evidence);
        profiles.write(row, doc, false, change, user);
        return "已保存";
    }

    private static Evidence evidence(Suggestion item, Target target, Source source, String session) {
        String previous = item.previousValue();
        String quote = item.previousQuote();
        boolean verified = item.scope() != MemoryScope.AGENT && previous != null && !previous.equals(item.value())
                && MemoryProfileService.validValue(target.rule().fields().get(item.field()), previous)
                && quote != null && quote.length() <= 400 && quote.contains(previous) && source.text().contains(quote)
                && quote.matches("(?is).*(以前|之前|曾经|原来|formerly|used to|previously).*");
        return new Evidence(source.messageId(), item.quote(), session, System.currentTimeMillis(),
                verified ? previous : null, verified ? quote : null);
    }

    static boolean eligible(Suggestion item, Target target, Source source, Document doc) {
        if (MemoryCommand.optsOut(source.text()) || item == null || item.scope() != target.rule().scope() || item.field() == null
                || !target.writable().contains(item.field()) || doc.forgotten().contains(item.field())) return false;
        FieldType type = target.rule().fields().get(item.field());
        if (type == null || !MemoryProfileService.validValue(type, item.value())) return false;
        if (item.quote() == null || item.quote().isBlank() || item.quote().length() > 400
                || !source.text().contains(item.quote())) return false;
        Evidence previous = doc.evidence().get(item.field());
        if (previous != null && previous.messageId() >= source.messageId()) return false;
        return !Objects.equals(doc.values().get(item.field()), item.value());
    }

    private boolean matches(MemoryProfileDO row, Target target) {
        return row != null && row.getRevision() == target.revision() && row.getForgetEpoch() == target.forgetEpoch()
                && "ACTIVE".equals(row.getStatus());
    }

    public List<MemoryView.Candidate> pending(MemoryScope scope, long agent, String user) {
        MemoryProfileDO row = profiles.find(scope, agent, user);
        if (row == null) return List.of();
        var result = new ArrayList<MemoryView.Candidate>();
        for (MemoryChangeDO change : mapper.pending(row.getId())) {
            var quotes = new LinkedHashMap<String, String>();
            json.map(secrets.decrypt(change.getEvidenceCiphertext()), Evidence.class)
                    .forEach((field, evidence) -> quotes.put(field, evidence.quote()));
            result.add(new MemoryView.Candidate(change.getId(),
                    json.map(secrets.decrypt(change.getPatchCiphertext()), String.class), quotes));
        }
        return result;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean review(MemoryScope scope, long agent, String user, long changeId, boolean approve) {
        return reviewOwned(scope, agent, user, user, changeId, approve);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean reviewUser(String user, String actor, long changeId, boolean approve) {
        return reviewOwned(MemoryScope.USER, 0, user, actor, changeId, approve);
    }

    // 专属策略仅切换为自动保存时，用户仍可亲自确认上一版留下的候选。
    private boolean authorizedAtReview(MemoryJobDO job, Target target) {
        if (authorizedAtWrite(job, target)) return true;
        Rule previous = target.rule();
        if (previous.scope() != MemoryScope.AGENT_USER || !previous.reviewRequired()
                || previous.revision() != target.policyRevision()) return false;
        // authorizedAtWrite 已锁定策略行，同一事务内核对所有影响候选的策略字段。
        Rule current = settings.rule(previous.scope(), job.getSourceAgentId());
        return current.enabled() && !current.reviewRequired()
                && current.revision() == previous.revision() + 1
                && current.expiryDays().equals(previous.expiryDays()) && current.backgroundExtraction() == previous.backgroundExtraction()
                && current.entitiesEnabled() == previous.entitiesEnabled() && current.fields().equals(previous.fields()) && current.prompt().equals(previous.prompt());
    }

    private boolean reviewOwned(MemoryScope scope, long agent, String user, String actor, long changeId, boolean approve) {
        var owner = profiles.find(scope, agent, user);
        if (owner == null) throw new IceeBootException(ResponseMessage.Agent.PERMISSION_DENIED);
        var row = mapper.lockProfile(owner.getId());
        var change = mapper.lockChange(row.getId(), changeId);
        if (change == null) throw new IceeBootException(ResponseMessage.Agent.PERMISSION_DENIED);
        MemorySettingsService.checkRevision("PENDING".equals(change.getStatus()));
        if (approve) {
            var job = jobs.get(change.getJobId());
            for (Target target : targets(job)) {
                if (target.profileId() != row.getId() || !matches(row, target) || !authorizedAtReview(job, target)) continue;
                Document doc = profiles.document(row);
                var patch = json.map(secrets.decrypt(change.getPatchCiphertext()), String.class);
                var evidence = json.map(secrets.decrypt(change.getEvidenceCiphertext()), Evidence.class);
                Source source = source(job);
                boolean valid = true;
                for (var entry : patch.entrySet()) {
                    var proof = evidence.get(entry.getKey());
                    if (proof == null || proof.messageId() != source.messageId() || !eligible(
                            new Suggestion(scope, entry.getKey(), entry.getValue(), proof.quote()), target, source, doc)) {
                        valid = false;
                        break;
                    }
                }
                if (!valid) continue;
                doc.values().putAll(patch);
                doc.evidence().putAll(evidence);
                profiles.write(row, doc, false, change, actor);
                return true;
            }
        }
        mapper.decide(changeId, approve ? "STALE" : "REJECTED", 0, actor, System.currentTimeMillis());
        return !approve;
    }
}
