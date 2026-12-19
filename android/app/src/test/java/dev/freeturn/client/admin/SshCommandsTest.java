package dev.freeturn.client.admin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.time.Instant;

import org.junit.Test;

import dev.freeturn.client.model.ClientPatch;
import dev.freeturn.client.model.ResetPeriod;

public class SshCommandsTest {
    private final SshCommands c = new SshCommands("/opt/ft/server", "/opt/ft/auth/clients.json");
    private static final String PREFIX = "env CLIENTS_FILE='/opt/ft/auth/clients.json' '/opt/ft/server' clients";

    @Test
    public void simpleCommands() {
        assertEquals(PREFIX + " list --json", c.list());
        assertEquals(PREFIX + " show 'abc' --json", c.show("abc"));
        assertEquals(PREFIX + " remove 'abc' --json", c.remove("abc"));
        assertEquals(PREFIX + " reset-usage 'abc' --json", c.resetUsage("abc"));
        assertEquals(PREFIX + " reset-devices 'abc' --json", c.resetDevices("abc"));
        assertEquals(PREFIX + " extend 'abc' 30 --json", c.extend("abc", 30));
        assertEquals(PREFIX + " disable 'abc' --json", c.enableOrDisable("abc", true));
        assertEquals(PREFIX + " enable 'abc' --json", c.enableOrDisable("abc", false));
    }

    @Test
    public void quotesDangerousValues() {
        assertEquals("'it'\\''s; rm -rf /'", ShellQuote.quote("it's; rm -rf /"));
        String cmd = c.show("a'; reboot; '");
        assertEquals(PREFIX + " show 'a'\\''; reboot; '\\''' --json", cmd);
    }

    @Test
    public void setBuildsFlagsInEqualsForm() {
        ClientPatch p = ClientPatch.builder().name("-Alice").comment("two words")
                .expiry(ClientPatch.Expiry.at(Instant.parse("2027-01-02T03:04:05Z")))
                .trafficLimit(50L << 30).resetPeriod(ResetPeriod.MONTHLY).maxDevices(3).bindDevices(true).build();
        assertEquals(PREFIX + " set 'id' '--name=-Alice' '--comment=two words' '--expires=2027-01-02T03:04:05Z'"
                + " '--traffic=53687091200B' '--reset=monthly' '--devices=3' '--bind=true' --json", c.set("id", p));
    }

    @Test
    public void unlimitedAndNeverMapToCliWords() {
        ClientPatch p = ClientPatch.builder().expiry(ClientPatch.Expiry.never()).trafficLimit(0L)
                .resetPeriod(ResetPeriod.NEVER).bindDevices(false).build();
        assertEquals(PREFIX + " set 'id' '--expires=never' '--traffic=unlimited' '--reset=none' '--bind=false' --json",
                c.set("id", p));
    }

    @Test
    public void setWithoutEditableFieldsIsNull() {
        assertNull(c.set("id", ClientPatch.builder().extendDays(5).disabled(true).build()));
        assertNull(c.set("id", ClientPatch.builder().build()));
    }

    @Test
    public void addWithAndWithoutId() {
        ClientPatch p = ClientPatch.builder().name("Bob").build();
        assertEquals(PREFIX + " add 'myid' '--name=Bob' --json", c.add("myid", p));
        assertEquals(PREFIX + " add '--name=Bob' --json", c.add(null, p));
        assertEquals(PREFIX + " add --json", c.add("", ClientPatch.builder().build()));
    }
}
