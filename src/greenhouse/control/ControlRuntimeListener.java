package greenhouse.control;

import jakarta.servlet.*;
import jakarta.servlet.annotation.WebListener;
import java.util.concurrent.*;

/** Durable deadlines survive application restarts. Missing migration is reported, never faked as zero. */
@WebListener
public final class ControlRuntimeListener implements ServletContextListener {
    private ScheduledExecutorService worker;
    @Override public void contextInitialized(ServletContextEvent e){worker=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"control-timeouts");t.setDaemon(true);return t;});worker.scheduleWithFixedDelay(new Runnable(){boolean failed;public void run(){try{new ControlService().expireDue();HeatingService.reconcile();failed=false;}catch(Exception x){if(!failed)e.getServletContext().log("Control processing unavailable; check migrations 37/39");failed=true;}}},1,2,TimeUnit.SECONDS);}
    @Override public void contextDestroyed(ServletContextEvent e){if(worker!=null)worker.shutdownNow();}
}
