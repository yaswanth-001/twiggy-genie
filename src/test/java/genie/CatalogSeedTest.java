package genie;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class CatalogSeedTest {
    private JdbcTemplate prepare(DriverManagerDataSource ds) {
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(ds);
        return new JdbcTemplate(ds);
    }

    private Catalog seed(DriverManagerDataSource ds) {
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx.execute(status->{
            var catalog=new Catalog(new JdbcTemplate(ds));
            try{catalog.run(null);return catalog;}
            catch(Exception e){throw new IllegalStateException(e);}
        });
    }

    private void complete(Catalog catalog,JdbcTemplate db) {
        assertEquals(120,catalog.restaurants().size());
        assertEquals(3000,catalog.dishes().size());
        assertEquals(120,db.queryForObject("select count(*) from restaurants",Integer.class));
        assertEquals(3000,db.queryForObject("select count(*) from dishes",Integer.class));
    }

    @Test void partialSeedIsRepairedWithoutOverwritingExistingData() {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:seed_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        var db=prepare(ds);
        complete(seed(ds),db);
        db.update("update restaurants set name='Preserved restaurant' where id='R001'");
        db.update("update dishes set name='Preserved dish' where id='D0001'");
        db.update("insert into accounts(id,city,address,diet,allergens,budget) values('seed-test','Bengaluru','Demo','veg','',500)");
        db.update("insert into cart(uid,dish_id,qty) values('seed-test','D0001',2)");
        String parent=db.queryForObject("select restaurant_id from dishes where id='D0001'",String.class);
        String missingRestaurant="R002".equals(parent)?"R003":"R002";
        db.update("delete from dishes where restaurant_id=?",missingRestaurant);
        db.update("delete from restaurants where id=?",missingRestaurant);
        db.update("delete from dishes where id='D3000'");
        assertTrue(db.queryForObject("select count(*) from dishes",Integer.class)<3000);

        var repaired=seed(ds);
        complete(repaired,db);
        assertEquals("Preserved restaurant",repaired.restaurants().get("R001").get("name"));
        assertEquals("Preserved dish",repaired.dishes().get("D0001").get("name"));
        assertEquals(2,db.queryForObject("select qty from cart where uid='seed-test' and dish_id='D0001'",Integer.class));
        complete(seed(ds),db);
        assertEquals("Preserved dish",db.queryForObject("select name from dishes where id='D0001'",String.class));
    }

    // Only run against an explicitly provisioned, empty, disposable local cluster.
    // Never point this test at an application or production database.
    @Test
    @EnabledIfSystemProperty(named="genie.seedTestPostgresUrl",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/genie_seed_test")
    void parallelPostgresColdStartsSerializeAndLoadCompleteCatalog() throws Exception {
        var ds=new DriverManagerDataSource(System.getProperty("genie.seedTestPostgresUrl"),"seedcheck","");
        var probe=new JdbcTemplate(ds);
        assertEquals(0,probe.queryForObject("select count(*) from information_schema.tables where table_schema='public'",Integer.class),"Test database must be empty");
        var db=prepare(ds);
        var executor=Executors.newFixedThreadPool(2);
        try(var hold=ds.getConnection()){
            hold.setAutoCommit(false);
            try(var statement=hold.createStatement()){
                statement.execute("lock table restaurants in share row exclusive mode");
            }
            var first=executor.submit(()->seed(ds));
            var second=executor.submit(()->seed(ds));
            String waiting="select count(*) from pg_locks where relation='restaurants'::regclass and mode='ShareRowExclusiveLock' and not granted";
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
            while(db.queryForObject(waiting,Integer.class)<2 && System.nanoTime()<deadline)Thread.sleep(20);
            assertEquals(2,db.queryForObject(waiting,Integer.class),"Both starters must be waiting for the same lock");
            hold.commit();
            complete(first.get(60,TimeUnit.SECONDS),db);
            complete(second.get(60,TimeUnit.SECONDS),db);
            db.update("update restaurants set name='Preserved restaurant' where id='R001'");
            complete(seed(ds),db);
            assertEquals("Preserved restaurant",db.queryForObject("select name from restaurants where id='R001'",String.class));
        }finally{executor.shutdownNow();}
    }
}
