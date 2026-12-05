package com.checkinn.db;

import org.junit.jupiter.api.Test;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class HostedRunnerTest {
    @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp;
    final String ref="abcdefghijklmnopqrst";
    String url(){return "jdbc:postgresql://db."+ref+".supabase.co:5432/postgres?sslmode=verify-full&sslrootcert=C%3A%2Fca.crt&currentSchema=public&connectTimeout=10";}
    @Test void permitsDirectAndSessionWithExactTlsContract() {
        assertThat(HostedRunner.validateUrl(url(),ref,"direct").getPort()).isEqualTo(5432);
        assertThat(HostedRunner.validateUrl(url().replace("db."+ref+".supabase.co","aws-1-ap-northeast-2.pooler.supabase.com"),ref,"session").getPort()).isEqualTo(5432);
    }
    @Test void postgres17IsAcceptedButUntestedMajorsStayBlocked() {
        for(int major:List.of(14,15,16,17)) HostedRunner.supportedMajor(major);
        for(int major:List.of(13,18,19)) assertThatThrownBy(()->HostedRunner.supportedMajor(major)).hasMessage("PINNED_FLYWAY_VERSION_REVIEW_REQUIRED");
        assertThat(org.flywaydb.core.Flyway.class.getProtectionDomain().getCodeSource().getLocation().toString()).contains("flyway-core-10.22.0.jar");
        assertThat(org.flywaydb.database.postgresql.PostgreSQLDatabase.class.getProtectionDomain().getCodeSource().getLocation().toString()).contains("flyway-database-postgresql-10.22.0.jar");
    }
    @Test void rejectsDangerousConnectionOptionsBeforeConnecting() {
        for(String u:List.of(url().replace("verify-full","require"),url().replace(":5432",":6543"),url().replace(ref,"zyxwvutsrqponmlkjihg"),url().replace("/postgres?","/other?"),url()+"&sslmode=disable",url()+"&sslfactory=anything",url()+"&options=-c%20role%3Dpostgres",url()+"&user=postgres",url()+"&%73slmode=require",url().replace("db."+ref+".supabase.co","127.0.0.1"),url().replace("db.","secret@db."))) {
            assertThatThrownBy(()->HostedRunner.validateUrl(u,ref,"direct")).isInstanceOf(RuntimeException.class);
        }
        assertThatThrownBy(()->HostedRunner.validateUrl(url(),ref,"transaction")).hasMessage("SESSION_OR_DIRECT_ONLY");
    }
    @Test void environmentAndFiveProjectMappingFailClosedWithoutSecrets() {
        Properties p=new Properties();p.setProperty("environment","local");
        assertThatThrownBy(()->HostedRunner.target(p,"user")).hasMessage("OWNER_ENVIRONMENT");
        p.setProperty("environment","supabase-dev");
        for(String o:HostedRunner.OWNERS){p.setProperty(o+".project",ref);p.setProperty(o+".login",o);}
        assertThatThrownBy(()->HostedRunner.target(p,"user")).hasMessage("DUPLICATE_PROJECT");
        assertThatThrownBy(()->HostedRunner.target(p,"place")).hasMessage("OWNER_ENVIRONMENT");
    }
    @Test void projectByProjectSetupStillRequiresFiveDistinctRefsAndRejectsDuplicateConfiguredLogins() {
        Properties p=new Properties();int i=0;
        for(String owner:HostedRunner.OWNERS)p.setProperty(owner+".project","aaaaaaaaaaaaaaaaaaa"+(char)('a'+i++));
        p.setProperty("user.login","user_migrator");HostedRunner.validateMappings(p);
        p.setProperty("hotel.login","user_migrator");
        assertThatThrownBy(()->HostedRunner.validateMappings(p)).hasMessage("DUPLICATE_LOGIN");
        p.remove("hotel.login");p.remove("hotel.project");
        assertThatThrownBy(()->HostedRunner.validateMappings(p)).hasMessage("MISSING_MANIFEST_FIELD");
    }
    HostedRunner.Target target(){return new HostedRunner.Target("user",ref,"direct",url(),"migrator","migrator",16,"hash","hash",new Properties());}
    Connection identityConnection(String user) throws Exception {
        return identityConnection(user,true);
    }
    Connection identityConnection(String user,boolean backendTls) throws Exception {
        Connection c=mock(Connection.class);
        Object[] values={"postgres",user,"migrator","160004","public",backendTls,0L};
        Statement[] statements=new Statement[values.length];
        for(int i=0;i<values.length;i++) {
            statements[i]=mock(Statement.class);ResultSet r=mock(ResultSet.class);
            when(statements[i].executeQuery(anyString())).thenReturn(r);when(r.next()).thenReturn(true);when(r.getObject(1)).thenReturn(values[i]);
        }
        when(c.createStatement()).thenReturn(statements[0],Arrays.copyOfRange(statements,1,statements.length));return c;
    }
    @Test void observingAnUnencryptedPoolerBackendNeverAuthorizesMigrationOrDirectPlaintext() throws Exception {
        var original=target();
        var session=new HostedRunner.Target(original.owner(),original.project(),"session",original.url(),original.login(),original.sqlUser(),original.major(),original.migrationSha(),original.inventorySha(),original.manifest());
        HostedRunner.identity(identityConnection("migrator",false),session,true);
        assertThatThrownBy(()->HostedRunner.identity(identityConnection("migrator",false),session,false)).hasMessage("SQL_BACKEND_TLS_REQUIRED_FOR_MIGRATION");
        assertThatThrownBy(()->HostedRunner.identity(identityConnection("migrator",false),original,true)).hasMessage("SQL_BACKEND_TLS_REQUIRED_FOR_MIGRATION");
    }
    @Test void eachPhysicalConnectionIsCheckedAndSecondMismatchClosesBeforeFlyway() throws Exception {
        DataSource delegate=mock(DataSource.class);Connection good=identityConnection("migrator"),bad=identityConnection("wrong_owner");
        when(delegate.getConnection()).thenReturn(good,bad);
        var ds=new HostedRunner.GuardedSource(target(),delegate,false,(c,t)->new HostedRunner.ClientTls("TLSv1.3"));
        assertThat(ds.getConnection()).isSameAs(good);
        assertThatThrownBy(ds::getConnection).isInstanceOf(SQLException.class).hasMessage("CONNECTION_GUARD_SQL_ROLE");
        verify(bad).close();verify(good).setReadOnly(true);verify(good).rollback();verify(good,never()).commit();
        assertThatThrownBy(()->ds.getConnection("override","secret")).hasMessage("NO_CREDENTIAL_OVERRIDE");
    }
    @Test void diagnosticCodesNeverForwardDriverMessagesOrSecrets() {
        assertThat(HostedRunner.safeFailureCode(new SQLException("password=synthetic-do-not-log jdbc:postgresql://private","42501"))).isEqualTo("SAFE_STOP_SQLSTATE_42501");
        assertThat(HostedRunner.safeFailureCode(new IllegalStateException("password=synthetic-do-not-log"))).isEqualTo("SAFE_STOP_IllegalStateException");
        assertThat(HostedRunner.safeFailureCode(new SQLException("CONNECTION_GUARD_SQL_TLS"))).isEqualTo("CONNECTION_GUARD_SQL_TLS");
    }
    @Test void unexpectedObjectsAndHistoryStopWithoutDdlOrDml() throws Exception {
        Connection c=mock(Connection.class);Statement s=mock(Statement.class);ResultSet r=mock(ResultSet.class);
        when(c.createStatement()).thenReturn(s);when(s.executeQuery(anyString())).thenReturn(r);when(r.next()).thenReturn(true);when(r.getObject(1)).thenReturn("flyway_schema_history");
        assertThatThrownBy(()->HostedRunner.cleanBusinessSchema(c)).hasMessage("EXISTING_HISTORY_STOP");
        verify(s,never()).execute(anyString());verify(s,never()).executeUpdate(anyString());
        reset(r);when(r.next()).thenReturn(true);when(r.getObject(1)).thenReturn(null,1L);
        assertThatThrownBy(()->HostedRunner.cleanBusinessSchema(c)).hasMessage("UNEXPECTED_PUBLIC_OBJECTS_STOP");
        verify(s,never()).execute(anyString());verify(s,never()).executeUpdate(anyString());
    }
    java.nio.file.Path canonicalDir(String... files) throws Exception {
        var dir=java.nio.file.Files.createTempDirectory(temp,"canonical");
        for(String name:files) java.nio.file.Files.writeString(dir.resolve(name),"-- synthetic "+name);
        return dir;
    }
    HostedRunner.Target chainTarget(java.nio.file.Path dir,Properties manifest) throws Exception {
        return new HostedRunner.Target("user",ref,"direct",url(),"migrator","migrator",16,HostedRunner.sha(dir.resolve("V1__canonical_schema.sql")),"hash",manifest);
    }
    @Test void canonicalChainAcceptsOnlyContiguousApprovedFiles() throws Exception {
        var dir=canonicalDir("V1__canonical_schema.sql","V2__review_reward_tasks.sql");
        Properties m=new Properties();
        var target=chainTarget(dir,m);
        assertThatThrownBy(()->HostedRunner.canonicalChain(dir,target)).hasMessage("CANONICAL_UNAPPROVED_MIGRATION");
        m.setProperty("user.v2Sha256","0".repeat(64));
        assertThatThrownBy(()->HostedRunner.canonicalChain(dir,target)).hasMessage("CANONICAL_UNAPPROVED_MIGRATION");
        String approvedV2=HostedRunner.sha(dir.resolve("V2__review_reward_tasks.sql"));
        m.setProperty("user.v2Sha256",approvedV2);
        var chain=HostedRunner.canonicalChain(dir,target);
        assertThat(chain).extracting(HostedRunner.CanonicalMigration::version).containsExactly(1,2);
        assertThat(chain.get(1).script()).isEqualTo("V2__review_reward_tasks.sql");
        // Another owner's approval key never approves this owner's file.
        m.remove("user.v2Sha256");m.setProperty("hotel.v2Sha256",approvedV2);
        assertThatThrownBy(()->HostedRunner.canonicalChain(dir,target)).hasMessage("CANONICAL_UNAPPROVED_MIGRATION");
        m.remove("hotel.v2Sha256");m.setProperty("user.v2Sha256",approvedV2);
        java.nio.file.Files.writeString(dir.resolve("V2__review_reward_tasks.sql"),"-- tampered after approval");
        assertThatThrownBy(()->HostedRunner.canonicalChain(dir,target)).hasMessage("CANONICAL_UNAPPROVED_MIGRATION");
        java.nio.file.Files.writeString(dir.resolve("V1__canonical_schema.sql"),"-- tampered V1");
        assertThatThrownBy(()->HostedRunner.canonicalChain(dir,target)).hasMessage("V1_HASH");
    }
    @Test void canonicalChainRejectsGapsForeignFilesAndStaleApprovals() throws Exception {
        var gap=canonicalDir("V1__canonical_schema.sql","V3__later.sql");
        Properties m=new Properties();m.setProperty("user.v3Sha256",HostedRunner.sha(gap.resolve("V3__later.sql")));
        assertThatThrownBy(()->HostedRunner.canonicalChain(gap,chainTarget(gap,m))).hasMessage("CANONICAL_VERSION_GAP");
        var noV1=canonicalDir("V2__only.sql");
        assertThatThrownBy(()->HostedRunner.canonicalChain(noV1,new HostedRunner.Target("user",ref,"direct",url(),"m","m",16,"hash","hash",new Properties()))).hasMessage("CANONICAL_VERSION_GAP");
        for(String foreign:List.of("R__repeatable.sql","V2_1__minor.sql","V02__padded.sql","U2__undo.sql","notes.txt","V1__canonical_schema.sql.bak")) {
            var dir=canonicalDir("V1__canonical_schema.sql",foreign);
            assertThatThrownBy(()->HostedRunner.canonicalChain(dir,chainTarget(dir,new Properties()))).hasMessage("CANONICAL_LOCATION_ONLY");
        }
        var renamed=canonicalDir("V1__other_name.sql");
        assertThatThrownBy(()->HostedRunner.canonicalChain(renamed,new HostedRunner.Target("user",ref,"direct",url(),"m","m",16,HostedRunner.sha(renamed.resolve("V1__other_name.sql")),"hash",new Properties()))).hasMessage("CANONICAL_LOCATION_ONLY");
        var duplicate=canonicalDir("V1__canonical_schema.sql","V2__a.sql","V2__b.sql");
        assertThatThrownBy(()->HostedRunner.canonicalChain(duplicate,chainTarget(duplicate,new Properties()))).hasMessage("CANONICAL_DUPLICATE_VERSION");
        var single=canonicalDir("V1__canonical_schema.sql");
        Properties stale=new Properties();stale.setProperty("user.v2Sha256","0".repeat(64));
        assertThatThrownBy(()->HostedRunner.canonicalChain(single,chainTarget(single,stale))).hasMessage("CANONICAL_MANIFEST_VERSION_MISSING");
        assertThat(HostedRunner.canonicalChain(single,chainTarget(single,new Properties()))).hasSize(1);
    }
    List<HostedRunner.CanonicalMigration> approvedChain(java.nio.file.Path dir) throws Exception {
        Properties m=new Properties();
        m.setProperty("user.v2Sha256",HostedRunner.sha(dir.resolve("V2__second.sql")));m.setProperty("user.v3Sha256",HostedRunner.sha(dir.resolve("V3__third.sql")));
        return HostedRunner.canonicalChain(dir,chainTarget(dir,m));
    }
    HostedRunner.AppliedMigration row(HostedRunner.CanonicalMigration m) {
        return new HostedRunner.AppliedMigration(String.valueOf(m.version()),m.script(),"SQL",true,HostedRunner.flywayChecksum(m));
    }
    @Test void upgradeHistoryMustBeAnExactSuccessfulCanonicalPrefix() throws Exception {
        var chain=approvedChain(canonicalDir("V1__canonical_schema.sql","V2__second.sql","V3__third.sql"));
        var v1=row(chain.get(0));var v2=row(chain.get(1));var v3=row(chain.get(2));
        assertThat(HostedRunner.appliedCanonicalPrefix(List.of(v1),chain)).isEqualTo(1);
        assertThat(HostedRunner.appliedCanonicalPrefix(List.of(v1,v2),chain)).isEqualTo(2);
        assertThat(HostedRunner.appliedCanonicalPrefix(List.of(v1,v2,v3),chain)).isEqualTo(3);
        for(var history:List.of(List.<HostedRunner.AppliedMigration>of(),List.of(v2),List.of(v1,v3),List.of(v2,v1),
                List.of(v1,new HostedRunner.AppliedMigration("2","V2__second.sql","SQL",false,v2.checksum())),
                List.of(v1,new HostedRunner.AppliedMigration("2","V2__renamed.sql","SQL",true,v2.checksum())),
                List.of(new HostedRunner.AppliedMigration("1","<< synthetic marker >>","BASELINE",true,null)),
                List.of(v1,new HostedRunner.AppliedMigration(null,"R__x.sql","SQL",true,1)),
                List.of(v1,v2,v3,new HostedRunner.AppliedMigration("4","V4__unknown.sql","SQL",true,1)))) {
            assertThatThrownBy(()->HostedRunner.appliedCanonicalPrefix(history,chain)).hasMessage("HISTORY_NOT_CANONICAL_PREFIX");
        }
        var edited=new HostedRunner.AppliedMigration("2","V2__second.sql","SQL",true,v2.checksum()+1);
        assertThatThrownBy(()->HostedRunner.appliedCanonicalPrefix(List.of(v1,edited),chain)).hasMessage("HISTORY_CHECKSUM_MISMATCH");
        assertThatThrownBy(()->HostedRunner.appliedCanonicalPrefix(List.of(new HostedRunner.AppliedMigration("1","V1__canonical_schema.sql","SQL",true,null)),chain)).hasMessage("HISTORY_CHECKSUM_MISMATCH");
    }
    @Test void verifyHistoryRequiresEveryVersionWithTheApprovedChecksum() throws Exception {
        var chain=approvedChain(canonicalDir("V1__canonical_schema.sql","V2__second.sql","V3__third.sql"));
        var v1=row(chain.get(0));var v2=row(chain.get(1));var v3=row(chain.get(2));
        HostedRunner.verifyHistory(List.of(v1,v2,v3),chain);
        assertThatThrownBy(()->HostedRunner.verifyHistory(List.of(v1,v2),chain)).hasMessage("HISTORY_COUNT");
        assertThatThrownBy(()->HostedRunner.verifyHistory(List.of(v1,v2,v3,v3),chain)).hasMessage("HISTORY_COUNT");
        assertThatThrownBy(()->HostedRunner.verifyHistory(List.of(v1,v3,v2),chain)).hasMessage("HISTORY_VERSION");
        assertThatThrownBy(()->HostedRunner.verifyHistory(List.of(v1,v2,new HostedRunner.AppliedMigration("3","V3__third.sql","SQL",false,v3.checksum())),chain)).hasMessage("HISTORY_VERSION");
        assertThatThrownBy(()->HostedRunner.verifyHistory(List.of(v1,v2,new HostedRunner.AppliedMigration("3","V3__third.sql","SQL",true,v3.checksum()^1)),chain)).hasMessage("HISTORY_CHECKSUM_MISMATCH");
    }
    @Test void flywayChecksumOfApprovedBytesMatchesWhatFlywayResolvesFromDisk() throws Exception {
        var root=java.nio.file.Path.of("../..").toRealPath();
        for(String owner:HostedRunner.OWNERS) {
            var dir=root.resolve(owner+"-service/src/main/resources/db/canonical");
            Properties m=new Properties();
            try(var files=java.nio.file.Files.list(dir)) {
                for(var f:files.toList()) {
                    var v=HostedRunner.CANONICAL_FILE.matcher(f.getFileName().toString());
                    if(v.matches() && !v.group(1).equals("1")) m.setProperty(owner+".v"+v.group(1)+"Sha256",HostedRunner.sha(f));
                }
            }
            var t=new HostedRunner.Target(owner,ref,"direct",url(),"m","m",17,HostedRunner.sha(dir.resolve("V1__canonical_schema.sql")),"hash",m);
            for(var migration:HostedRunner.canonicalChain(dir,t)) {
                var resource=new org.flywaydb.core.internal.resource.filesystem.FileSystemResource(new org.flywaydb.core.api.Location("filesystem:"+dir.toString().replace('\\','/')),dir.resolve(migration.script()).toString(),java.nio.charset.StandardCharsets.UTF_8,false);
                assertThat(HostedRunner.flywayChecksum(migration)).as(migration.script()).isEqualTo(org.flywaydb.core.internal.resolver.ChecksumCalculator.calculate(resource));
            }
        }
    }
    @Test void flywayRunsAPrivateCopyOfExactlyTheHashedBytes() throws Exception {
        var dir=canonicalDir("V1__canonical_schema.sql","V2__second.sql","V3__third.sql");
        var chain=approvedChain(dir);
        java.nio.file.Files.writeString(dir.resolve("V2__second.sql"),"-- swapped after hashing");
        var staged=HostedRunner.stageApproved(chain);
        try {
            assertThat(staged).isNotEqualTo(dir);
            try(var files=java.nio.file.Files.list(staged)) {assertThat(files.map(f->f.getFileName().toString()).sorted().toList()).containsExactly("V1__canonical_schema.sql","V2__second.sql","V3__third.sql");}
            for(var m:chain) assertThat(java.nio.file.Files.readAllBytes(staged.resolve(m.script()))).isEqualTo(m.bytes());
            if(java.nio.file.FileSystems.getDefault().supportedFileAttributeViews().contains("posix"))
                assertThat(java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(staged))).isEqualTo("rwx------");
        } finally {HostedRunner.deleteStaged(staged);}
        assertThat(java.nio.file.Files.exists(staged)).isFalse();
    }
    @Test void filesChangedAfterApprovalStopBeforeFlyway() throws Exception {
        var dir=canonicalDir("V1__canonical_schema.sql","V2__second.sql","V3__third.sql");
        Properties m=new Properties();
        m.setProperty("user.v2Sha256",HostedRunner.sha(dir.resolve("V2__second.sql")));m.setProperty("user.v3Sha256",HostedRunner.sha(dir.resolve("V3__third.sql")));
        var target=chainTarget(dir,m);
        var chain=HostedRunner.canonicalChain(dir,target);
        HostedRunner.requireUnchanged(dir,target,chain);
        java.nio.file.Files.writeString(dir.resolve("V3__third.sql"),"-- changed");
        assertThatThrownBy(()->HostedRunner.requireUnchanged(dir,target,chain)).hasMessage("CANONICAL_FILES_CHANGED_STOP");
        m.setProperty("user.v3Sha256",HostedRunner.sha(dir.resolve("V3__third.sql")));
        assertThatThrownBy(()->HostedRunner.requireUnchanged(dir,target,chain)).hasMessage("CANONICAL_FILES_CHANGED_STOP");
    }
    @Test void writeGateRequiresPendingFilesApprovedStartAndPinnedInventory() {
        HostedRunner.requireWritable(1,3,1,"a","a");
        assertThatThrownBy(()->HostedRunner.requireWritable(3,3,1,"a","a")).hasMessage("NO_PENDING_CANONICAL_MIGRATIONS");
        assertThatThrownBy(()->HostedRunner.requireWritable(2,3,1,"a","a")).hasMessage("APPROVAL_FROM_VERSION");
        assertThatThrownBy(()->HostedRunner.requireWritable(0,3,1,"a","a")).hasMessage("APPROVAL_FROM_VERSION");
        assertThatThrownBy(()->HostedRunner.requireWritable(1,3,1,"a","b")).hasMessage("INVENTORY_CHANGED_STOP");
    }
    @Test void upgradeBindsTheUpgradeInventoryPinNotTheBootstrapInventory() {
        Properties m=new Properties();
        var bootstrap=new HostedRunner.Target("user",ref,"direct",url(),"m","m",17,"v1","bootstrap-inventory",m);
        assertThat(HostedRunner.forCommand(bootstrap,false,true).inventorySha()).isEqualTo("bootstrap-inventory");
        assertThatThrownBy(()->HostedRunner.forCommand(bootstrap,true,true)).hasMessage("UPGRADE_INVENTORY_PIN_REQUIRED");
        assertThat(HostedRunner.forCommand(bootstrap,true,false).inventorySha()).isEmpty();
        m.setProperty("user.upgradeInventorySha256"," ");
        assertThatThrownBy(()->HostedRunner.forCommand(bootstrap,true,true)).hasMessage("UPGRADE_INVENTORY_PIN_REQUIRED");
        m.setProperty("user.upgradeInventorySha256","not-a-hash");
        assertThatThrownBy(()->HostedRunner.forCommand(bootstrap,true,true)).hasMessage("UPGRADE_INVENTORY_PIN_REQUIRED");
        m.setProperty("hotel.upgradeInventorySha256","c".repeat(64));
        assertThatThrownBy(()->HostedRunner.forCommand(bootstrap,true,true)).hasMessage("UPGRADE_INVENTORY_PIN_REQUIRED");
        m.setProperty("user.upgradeInventorySha256","a".repeat(64));
        assertThat(HostedRunner.forCommand(bootstrap,true,true).inventorySha()).isEqualTo("a".repeat(64));
    }
    @Test void symlinksAndSubdirectoriesAreNeverCanonicalFiles() throws Exception {
        var subdirectory=canonicalDir("V1__canonical_schema.sql");
        java.nio.file.Files.createDirectory(subdirectory.resolve("V2__nested.sql"));
        assertThatThrownBy(()->HostedRunner.canonicalChain(subdirectory,chainTarget(subdirectory,new Properties()))).hasMessage("CANONICAL_LOCATION_ONLY");
        var linked=canonicalDir("V1__canonical_schema.sql");
        var outside=java.nio.file.Files.writeString(temp.resolve("outside.sql"),"-- outside");
        try {java.nio.file.Files.createSymbolicLink(linked.resolve("V2__linked.sql"),outside);}
        catch(java.io.IOException|UnsupportedOperationException noSymlinkPrivilege) {
            org.junit.jupiter.api.Assumptions.abort("symbolic links are not permitted for this account");
        }
        Properties m=new Properties();m.setProperty("user.v2Sha256",HostedRunner.sha(outside));
        assertThatThrownBy(()->HostedRunner.canonicalChain(linked,chainTarget(linked,m))).hasMessage("CANONICAL_LOCATION_ONLY");
    }
    Properties approval(java.nio.file.Path manifest,String operation) throws Exception {
        Properties a=new Properties();
        a.setProperty("operation",operation);a.setProperty("environment","supabase-dev");a.setProperty("service","user");a.setProperty("project",ref);
        a.setProperty("manifestSha256",HostedRunner.sha(manifest));a.setProperty("inventorySha256","hash");
        a.setProperty("approvedBy","synthetic-test-only");a.setProperty("expiresAt",java.time.Instant.now().plusSeconds(300).toString());
        for(String key:List.of("mappingApproved","migrationApproved","securityReviewed","dataApiDisabledOrPublicUnexposed","exclusiveDdlWindow","appsStopped"))a.setProperty(key,"true");
        return a;
    }
    @Test void approvalBindsExactTargetHashesScopeExpiryAndSecurity() throws Exception {
        var manifest=temp.resolve("synthetic-manifest");java.nio.file.Files.writeString(manifest,"synthetic");
        var dir=canonicalDir("V1__canonical_schema.sql");var target=chainTarget(dir,new Properties());
        var chain=HostedRunner.canonicalChain(dir,target);
        Properties a=approval(manifest,"canonical-v1");a.setProperty("v1Sha256",chain.get(0).sha());
        assertThat(HostedRunner.validateApproval(target,manifest,chain,false,a)).isZero();
        for(var entry:Map.of("project","wrong","service","hotel","manifestSha256","wrong","v1Sha256","wrong","inventorySha256","wrong","migrationApproved","false","securityReviewed","false","expiresAt","2000-01-01T00:00:00Z","operation","canonical-upgrade").entrySet()) {
            Properties invalid=new Properties();invalid.putAll(a);invalid.setProperty(entry.getKey(),entry.getValue());
            assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,false,invalid)).isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,false,new Properties())).isInstanceOf(IllegalStateException.class);
    }
    @Test void freshBootstrapApprovalCoversExactlyEveryFile() throws Exception {
        var manifest=temp.resolve("synthetic-manifest");java.nio.file.Files.writeString(manifest,"synthetic");
        var dir=canonicalDir("V1__canonical_schema.sql","V2__second.sql","V3__third.sql");
        var chain=approvedChain(dir);var target=chainTarget(dir,new Properties());
        Properties a=approval(manifest,"canonical-bootstrap");a.setProperty("toVersion","3");
        for(var m:chain)a.setProperty("v"+m.version()+"Sha256",m.sha());
        assertThat(HostedRunner.validateApproval(target,manifest,chain,false,a)).isZero();
        Properties legacy=new Properties();legacy.putAll(a);legacy.setProperty("operation","canonical-v1");
        assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,false,legacy)).hasMessage("APPROVAL_SCOPE");
        Properties missing=new Properties();missing.putAll(a);missing.remove("v3Sha256");
        assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,false,missing)).hasMessage("APPROVAL_HASH");
        Properties tampered=new Properties();tampered.putAll(a);tampered.setProperty("v2Sha256","0".repeat(64));
        assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,false,tampered)).hasMessage("APPROVAL_HASH");
        Properties extra=new Properties();extra.putAll(a);extra.setProperty("v4Sha256","0".repeat(64));
        assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,false,extra)).hasMessage("APPROVAL_EXACT_PENDING_SET");
        Properties noTarget=new Properties();noTarget.putAll(a);noTarget.remove("toVersion");
        assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,false,noTarget)).hasMessage("MISSING_MANIFEST_FIELD");
        Properties range=new Properties();range.putAll(a);range.setProperty("toVersion","2");
        assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,false,range)).hasMessage("APPROVAL_VERSION_RANGE");
    }
    @Test void upgradeApprovalCoversExactlyThePendingFiles() throws Exception {
        var manifest=temp.resolve("synthetic-manifest");java.nio.file.Files.writeString(manifest,"synthetic");
        var dir=canonicalDir("V1__canonical_schema.sql","V2__second.sql","V3__third.sql");
        var chain=approvedChain(dir);var target=chainTarget(dir,new Properties());
        Properties a=approval(manifest,"canonical-upgrade");a.setProperty("fromVersion","1");a.setProperty("toVersion","3");
        a.setProperty("v2Sha256",chain.get(1).sha());a.setProperty("v3Sha256",chain.get(2).sha());
        assertThat(HostedRunner.validateApproval(target,manifest,chain,true,a)).isEqualTo(1);
        assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,false,a)).hasMessage("APPROVAL_SCOPE");
        Properties withV1=new Properties();withV1.putAll(a);withV1.setProperty("v1Sha256",chain.get(0).sha());
        assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,true,withV1)).hasMessage("APPROVAL_EXACT_PENDING_SET");
        Properties from2=new Properties();from2.putAll(a);from2.setProperty("fromVersion","2");
        assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,true,from2)).hasMessage("APPROVAL_EXACT_PENDING_SET");
        from2.remove("v2Sha256");
        assertThat(HostedRunner.validateApproval(target,manifest,chain,true,from2)).isEqualTo(2);
        for(String from:List.of("0","3")) {
            Properties invalid=new Properties();invalid.putAll(a);invalid.setProperty("fromVersion",from);
            assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,true,invalid)).hasMessage("APPROVAL_VERSION_RANGE");
        }
        Properties tampered=new Properties();tampered.putAll(a);tampered.setProperty("v3Sha256","0".repeat(64));
        assertThatThrownBy(()->HostedRunner.validateApproval(target,manifest,chain,true,tampered)).hasMessage("APPROVAL_HASH");
    }
    @Test void eventReviewRequiresExactHashOwnerProjectV1AndSafeAttributes() throws Exception {
        var events=HostedRunner.JSON.createArrayNode();
        for(var entry:HostedRunner.PLATFORM_EVENTS.entrySet()) {
            String name=entry.getKey();var event=HostedRunner.JSON.createObjectNode();
            event.put("name",name);event.put("functionName",entry.getValue());event.put("triggerOwner","supabase_admin");event.put("functionOwner","supabase_admin");
            event.put("functionSchema","extensions");event.put("language","plpgsql");event.put("securityDefiner",false);event.put("enabled","O");
            event.put("functionIdentityArguments","");event.putNull("extension");event.put("definition","synthetic fixture only");
            event.put("functionAcl","synthetic");event.set("config",HostedRunner.JSON.valueToTree(List.of("search_path=\"\"")));
            event.put("event",Set.of("issue_graphql_placeholder","pgrst_drop_watch").contains(name)?"sql_drop":"ddl_command_end");
            if(name.startsWith("issue_"))event.set("tags",HostedRunner.JSON.valueToTree(List.of(name.equals("issue_graphql_placeholder")?"DROP EXTENSION":"CREATE EXTENSION")));
            else event.putNull("tags");events.add(event);
        }
        var review=HostedRunner.JSON.createObjectNode();review.put("formatVersion",1);review.put("status","STATIC_REVIEWED_NOT_MIGRATION_APPROVAL");
        review.put("owner","user");review.put("project",ref);review.put("serverMajor",17);review.put("v1Sha256","hash");review.set("eventTriggers",events);
        var file=temp.resolve("review.json");HostedRunner.JSON.writeValue(file.toFile(),review);
        Properties p=new Properties();p.setProperty("user.eventTriggerReviewSha256",HostedRunner.sha(file));
        var target=new HostedRunner.Target("user",ref,"direct",url(),"migrator","migrator",17,"hash","hash",p);
        assertThat(HostedRunner.checkedEventReview(target,file).size()).isEqualTo(6);
        p.setProperty("user.eventTriggerReviewSha256","wrong");
        assertThatThrownBy(()->HostedRunner.checkedEventReview(target,file)).hasMessage("EVENT_REVIEW_HASH");
        for(String key:List.of("owner","project","v1Sha256","status")) {
            var invalid=review.deepCopy();invalid.put(key,"wrong");HostedRunner.JSON.writeValue(file.toFile(),invalid);p.setProperty("user.eventTriggerReviewSha256",HostedRunner.sha(file));
            assertThatThrownBy(()->HostedRunner.checkedEventReview(target,file)).isInstanceOf(IllegalStateException.class);
        }
        var invalid=review.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)invalid.path("eventTriggers").get(0)).put("securityDefiner",true);
        HostedRunner.JSON.writeValue(file.toFile(),invalid);p.setProperty("user.eventTriggerReviewSha256",HostedRunner.sha(file));
        assertThatThrownBy(()->HostedRunner.checkedEventReview(target,file)).hasMessage("EVENT_REVIEW_ATTRIBUTES");
    }
}
