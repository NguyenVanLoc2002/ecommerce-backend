package com.locnguyen.ecommerce.domains.customer.loyalty.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyOperationsModels.CachedReport;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Eight fixed Redis slots, each reserved before build and capped to 8 MiB encoded report data.
 * Lease+token fencing, atomic publication, bounded expiry; no business table or writer lock.
 * All keys share the same hash tag so scripts also function with Redis Cluster.
 */
@Component
@RequiredArgsConstructor
public class LoyaltyReportCache {
    private static final int MAX_BYTES=8*1024*1024;
    public static final Duration TTL=Duration.ofMinutes(5);
    private static final SecureRandom RANDOM=new SecureRandom();
    private static final List<String> KEYS=IntStream.range(0,8).mapToObj(i->"locen:{loyalty-operations-report-v1}:slot:"+i).toList();
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private static final DefaultRedisScript<Long> RESERVE=new DefaultRedisScript<>("""
            local available=0
            local count=0
            for i,key in ipairs(KEYS) do
                local owner=redis.call('HGET',key,'owner')
                if not owner then
                    if available==0 then available=i end
                elseif owner==ARGV[1] then
                    if redis.call('HGET',key,'state')=='BUILDING' then return -1 end
                    count=count+1
                end
            end
            if count>=2 or available==0 then return -1 end
            local k=KEYS[available]
            redis.call('HSET',k,'owner',ARGV[1],'token',ARGV[2],'state','BUILDING')
            redis.call('PEXPIRE',k,30000)
            return available
            """,Long.class);
    private static final DefaultRedisScript<Long> PUBLISH=new DefaultRedisScript<>("""
            if redis.call('HGET',KEYS[1],'token')~=ARGV[1] or redis.call('HGET',KEYS[1],'state')~='BUILDING' then return 0 end
            if string.len(ARGV[2])>8388608 then return 0 end
            redis.call('HSET',KEYS[1],'state','READY','payload',ARGV[2])
            redis.call('PEXPIRE',KEYS[1],300000)
            return 1
            """,Long.class);
    private static final DefaultRedisScript<Long> RELEASE=new DefaultRedisScript<>("""
            if redis.call('HGET',KEYS[1],'token')==ARGV[1] then return redis.call('DEL',KEYS[1]) end
            return 0
            """,Long.class);
    private static final DefaultRedisScript<String> GET=new DefaultRedisScript<>("""
            for _,key in ipairs(KEYS) do
                if redis.call('HGET',key,'token')==ARGV[1] then
                    if redis.call('HGET',key,'owner')~=ARGV[2] then return 'FORBIDDEN' end
                    if redis.call('HGET',key,'state')=='READY' then
                        return redis.call('HGET',key,'payload')
                    end
                end
            end
            return 'STALE'
            """,String.class);
    public record Lease(String key,String token) {}
    public Lease reserve(String actor) {
        byte[] bytes=new byte[32];RANDOM.nextBytes(bytes);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        try {
            Long slot=redis.execute(RESERVE,KEYS,actor,token);
            if (slot==null||slot<1||slot>KEYS.size())
                throw new AppException(ErrorCode.VALIDATION_ERROR,"Loyalty capacity reached; wait for an existing report to expire");
            return new Lease(KEYS.get(slot.intValue()-1),token);
        } catch (DataAccessException e) { throw unavailable(); }
    }
    public void publish(Lease lease,CachedReport snapshot) {
        try {
            byte[] bytes=json.writeValueAsBytes(snapshot);
            if(bytes.length>MAX_BYTES)
                throw new AppException(ErrorCode.VALIDATION_ERROR,"Loyalty snapshot exceeds byte limit; choose shorter dates");
            Long ok=redis.execute(PUBLISH,List.of(lease.key()),lease.token(),new String(bytes,StandardCharsets.UTF_8));
            if(!Long.valueOf(1).equals(ok)) throw unavailable();
        } catch (DataAccessException|JsonProcessingException e) { throw unavailable(); }
    }
    public CachedReport load(String token,String actor) {
        if(token==null||!token.matches("[A-Za-z0-9_-]{43}"))
            throw new AppException(ErrorCode.BAD_REQUEST,"Invalid Loyalty report token");
        try {
            String payload=redis.execute(GET,KEYS,token,actor);
            if ("FORBIDDEN".equals(payload)) throw new AppException(ErrorCode.FORBIDDEN);
            if(payload==null||"STALE".equals(payload)) throw unavailable();
            return json.readValue(payload,CachedReport.class);
        } catch (DataAccessException|JsonProcessingException e) { throw unavailable(); }
    }
    public void release(Lease lease) {
        try { redis.execute(RELEASE,List.of(lease.key()),lease.token()); }
        catch (DataAccessException ignored) { /* short lease/report TTL still bounds retained data */ }
    }
    private static AppException unavailable() {
        return new AppException(ErrorCode.CONCURRENT_MODIFICATION,"Loyalty report unavailable or expired; reload summary");
    }
}
