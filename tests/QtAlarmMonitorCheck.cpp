// 连接独立测试Tomcat，复用平台登录会话，不向正式库写入数据。
#include "AlarmMonitor.h"
#include <QApplication>
#include <QNetworkAccessManager>
#include <QNetworkCookieJar>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QUrlQuery>
#include <QFile>
#include <QFileInfo>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTableWidget>
#include <QLabel>
#include <QTimer>
#include <QEventLoop>
#include <QDebug>
#include <functional>

static QString evidencePath;
static void check(bool value,const char* name){
    if(!evidencePath.isEmpty()){QFile log(evidencePath);if(log.open(QIODevice::WriteOnly|QIODevice::Append))log.write(QByteArray(value?"PASS ":"FAIL ")+name+"\n");}
    if(!value)qFatal("FAIL %s",name);qInfo("PASS %s",name);
}
static bool waitFor(const std::function<bool()>& condition){
    QEventLoop loop;QTimer poll,timeout;poll.setInterval(50);timeout.setSingleShot(true);
    QObject::connect(&poll,&QTimer::timeout,&loop,[&]{if(condition())loop.quit();});
    QObject::connect(&timeout,&QTimer::timeout,&loop,&QEventLoop::quit);
    poll.start();timeout.start(10000);loop.exec();return condition();
}
int main(int argc,char** argv){
    QApplication app(argc,argv);
    if(argc==4){evidencePath=QFileInfo(QString::fromLocal8Bit(argv[1])).absolutePath()+"/qt-panel-checks.txt";QFile log(evidencePath);log.open(QIODevice::WriteOnly|QIODevice::Truncate);}
    check(argc==4,"arguments: isolated fixture JSON, private password file, QA base URL");
    const QUrl base(QString::fromLocal8Bit(argv[3]));
    check(base.host()=="127.0.0.1"&&base.port()==10142,"only isolated local Tomcat allowed");
    QFile file(QString::fromLocal8Bit(argv[1]));check(file.open(QIODevice::ReadOnly),"fixture available");
    const auto fixture=QJsonDocument::fromJson(file.readAll()).object();
    QFile secret(QString::fromLocal8Bit(argv[2]));check(secret.open(QIODevice::ReadOnly),"private QA login configured");
    QNetworkAccessManager session;
    QUrlQuery form;form.addQueryItem("action","login");form.addQueryItem("username","manager");form.addQueryItem("password",QString::fromUtf8(secret.readAll()).trimmed());
    QNetworkRequest login(QUrl(base.toString()+"/user_center_servlet_action"));
    login.setHeader(QNetworkRequest::ContentTypeHeader,"application/x-www-form-urlencoded");
    login.setAttribute(QNetworkRequest::RedirectPolicyAttribute,QNetworkRequest::ManualRedirectPolicy);
    auto* response=session.post(login,form.query(QUrl::FullyEncoded).toUtf8());bool finished=false;
    QObject::connect(response,&QNetworkReply::finished,[&]{finished=true;});check(waitFor([&]{return finished;}),"public login response received");
    check(response->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt()==302,"platform login succeeded");response->deleteLater();
    AlarmMonitor monitor;
    const qint64 house=fixture.value("autoHouse").toVariant().toLongLong();
    monitor.setGreenhouse(house);monitor.setSession(&session,base);
    auto tables=monitor.findChildren<QTableWidget*>();check(tables.size()==3,"one shared Qt panel has three evidence tables");
    check(waitFor([&]{return tables[1]->rowCount()>0&&tables[2]->rowCount()>0;}),"live active alarms and control receipts read with shared session");
    check(tables[1]->item(0,0)->text()==fixture.value("autoEventId").toVariant().toString(),"same actual event ID as HTTP evidence displayed");
    check(tables[2]->item(0,4)->text()=="simulated"&&tables[2]->item(0,5)->text()=="failed","failed simulated receipt remains visible");
    monitor.showJudgements(QJsonArray{QJsonObject{{"sample_id","12345"},{"sample_key","explicit-simulated-test"},{"ingest_status","accepted"},{"alarm_status","RECOVERY_PENDING"}}});
    check(tables[0]->rowCount()==1&&tables[0]->item(0,0)->text()=="12345"&&tables[0]->item(0,3)->text()=="RECOVERY_PENDING","committed judgement IDs and pending recovery displayed without recalculation");
    // 等待上次刷新完成，清掉客户端会话后再读取，不能把401显示成0条。
    waitFor([&]{for(auto* label:monitor.findChildren<QLabel*>())if(label->text().contains(QStringLiteral("业务记录已刷新")))return true;return false;});
    session.setCookieJar(new QNetworkCookieJar(&session));monitor.refresh();
    check(waitFor([&]{for(auto* label:monitor.findChildren<QLabel*>())if(label->text().contains(QStringLiteral("已失效")))return true;return false;}),"expired shared session clearly reported");
    check(tables[1]->rowCount()==0&&tables[2]->rowCount()==0,"account loss clears previous business rows");
    qInfo("Qt alarm panel: 13 checks passed; public login UI remains owned by shared login module");return 0;
}
