package com.pratham.alert_service.energy;

import java.math.BigDecimal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.*;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@Slf4j
class Delivery {
    record Pending(long id, String metric, BigDecimal observed, BigDecimal thresholdValue, String measuredAt) {}
    private final JdbcClient db;
    private final JavaMailSender mail;
    private final String recipient;

    Delivery(JdbcClient db, JavaMailSender mail, @Value("${alerts.demo-recipient:demo@example.test}") String recipient) {
        this.db = db;
        this.mail = mail;
        this.recipient = recipient;
    }

    @Scheduled(fixedDelay=2000)
    public void deliver() {
        var pending = db.sql("""
                SELECT a.id,r.metric,a.observed,a.threshold_value,a.measured_at
                FROM energy_alert a JOIN energy_rule r ON r.id=a.rule_id
                WHERE a.delivery='PENDING' ORDER BY a.id LIMIT 25
                """).query(Pending.class).list();
        for (var item : pending) {
            if (db.sql("UPDATE energy_alert SET delivery='SENDING', attempts=attempts+1 WHERE id=? AND delivery='PENDING'")
                    .param(item.id()).update()!=1) continue;
            var message = new SimpleMailMessage();
            message.setFrom("tracker@example.test");
            message.setTo(recipient);
            message.setSubject("Energy alert #" + item.id() + " — " + item.metric());
            message.setText("%s at %s exceeded %s on %s".formatted(item.metric(), item.observed(),
                    item.thresholdValue(), item.measuredAt()));
            try {
                mail.send(message);
                db.sql("UPDATE energy_alert SET delivery='SENT' WHERE id=?").param(item.id()).update();
            } catch (MailException ex) {
                db.sql("UPDATE energy_alert SET delivery=IF(attempts>=3,'FAILED','PENDING') WHERE id=?")
                        .param(item.id()).update();
                log.warn("Mail delivery failed for alert {}", item.id());
            }
        }
    }
}
