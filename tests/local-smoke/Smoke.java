import dev.pulse.security.SsrfGuard;
import dev.pulse.TestProps;
import dev.pulse.analytics.LatencyHistogram;
import dev.pulse.incident.MonitorStateMachine;
import dev.pulse.monitor.MonitorStatus;
import java.net.*;
class Smoke {
 static int n=0;
 static void check(boolean yes){ if(!yes)throw new AssertionError("assertion "+(n+1));n++; }
 static void reject(Runnable r){try{r.run();throw new AssertionError("accepted invalid input");}catch(IllegalArgumentException e){n++;}}
 public static void main(String[] a)throws Exception{
  var g=new SsrfGuard(TestProps.props(false));
  for(String ip:new String[]{"127.0.0.1","169.254.169.254","10.0.0.1","192.168.1.1","100.64.0.1","::1","fd00:ec2::254","::ffff:127.0.0.1","2002:7f00::1","64:ff9b::a9fe:a9fe"})check(SsrfGuard.isBlocked(InetAddress.getByName(ip)));
  for(String ip:new String[]{"8.8.8.8","1.1.1.1","2606:4700:4700::1111"})check(!SsrfGuard.isBlocked(InetAddress.getByName(ip)));
  for(String u:new String[]{"http://localhost/","http://169.254.169.254/","http://[::1]/","http://2130706433/","http://user:password@example.com/","http://example.com:22/","file:///etc/passwd","http://metadata/"})reject(()->g.validateUrl(u));
  reject(()->g.validateHostName(null));reject(()->g.validateHostName("service"));
  check(g.validateUrl("https://example.com/health").getHost().equals("example.com"));
  check(new SsrfGuard(TestProps.props(true)).validateUrl("http://localhost:9999/").getPort()==9999);
  var h=new LatencyHistogram();h.add(100);h.add(200);check(h.total()==2);check(h.percentile(.95)>100);var h2=new LatencyHistogram();h2.merge(h.toList());check(h2.total()==2);
  var c=new MonitorStateMachine.Config(2,1,200);var s=new MonitorStateMachine.State(MonitorStatus.OPERATIONAL,0,0,0);var failure=new MonitorStateMachine.Observation(false,100,"HTTP_SERVER_ERROR",false);
  var d=MonitorStateMachine.evaluate(s,c,failure);check(d.next().status()==MonitorStatus.OPERATIONAL);d=MonitorStateMachine.evaluate(d.next(),c,failure);check(d.next().status()==MonitorStatus.DOWN);check(d.actions().size()==1);d=MonitorStateMachine.evaluate(d.next(),c,new MonitorStateMachine.Observation(true,50,null,false));check(d.next().status()==MonitorStatus.OPERATIONAL);check(d.actions().size()==1);
  System.out.println("Isolated JDK smoke assertions: "+n+" passed; actual source with annotation stubs; not Spring integration tests");
 }
}
