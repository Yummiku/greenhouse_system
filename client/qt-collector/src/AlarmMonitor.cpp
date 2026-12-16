#include "AlarmMonitor.h"
#include <QNetworkAccessManager>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QJsonDocument>
#include <QJsonObject>
#include <QUrlQuery>
#include <QVBoxLayout>
#include <QTableWidget>
#include <QHeaderView>
#include <QLabel>
#include <QPushButton>
#include <QTimer>
#include <QRegularExpression>

namespace {
QString value(const QJsonObject& row, const QString& key) {
    const auto v = row.value(key);
    return v.isString() ? v.toString() : v.isDouble() ? QString::number(v.toDouble(), 'f', 0) : QStringLiteral("—");
}
QTableWidget* table(const QStringList& columns, QWidget* parent) {
    auto* t = new QTableWidget(0, columns.size(), parent);
    t->setHorizontalHeaderLabels(columns);
    t->setEditTriggers(QAbstractItemView::NoEditTriggers);
    t->horizontalHeader()->setSectionResizeMode(QHeaderView::ResizeToContents);
    t->horizontalHeader()->setStretchLastSection(true);
    t->setMinimumHeight(130);
    return t;
}
void append(QTableWidget* t, const QStringList& cells) {
    const int row = t->rowCount(); t->insertRow(row);
    for (int i = 0; i < cells.size(); ++i) t->setItem(row, i, new QTableWidgetItem(cells[i]));
}
}
AlarmMonitor::AlarmMonitor(QWidget* parent) : QWidget(parent) {
    auto* layout = new QVBoxLayout(this);
    m_status = new QLabel(QStringLiteral("报警业务等待公共登录会话；采集凭据不能代替账号登录。"), this);
    m_status->setWordWrap(true); layout->addWidget(m_status);
    auto* button = new QPushButton(QStringLiteral("刷新活动报警与控制回执"), this);
    connect(button, &QPushButton::clicked, this, &AlarmMonitor::refresh); layout->addWidget(button);
    layout->addWidget(new QLabel(QStringLiteral("本批采样判定（编号与网页一致；重复上传不重新判定）"), this));
    m_samples = table({"sample_id", "sample_key", "入库状态", "报警判定"}, this); layout->addWidget(m_samples);
    layout->addWidget(new QLabel(QStringLiteral("本棚活动报警（最多显示最近50个；不等于异常样本次数）"), this));
    m_alarms = table({"event_id", "指标", "来源", "最近异常值", "状态", "首次采样"}, this); layout->addWidget(m_alarms);
    layout->addWidget(new QLabel(QStringLiteral("本棚最近控制及回执（当前均为模拟，无实物执行证明）"), this));
    m_commands = table({"command_id", "设备", "动作", "来源", "模式", "状态", "回执", "操作人"}, this); layout->addWidget(m_commands);
    m_timer = new QTimer(this); m_timer->setInterval(30000);
    connect(m_timer, &QTimer::timeout, this, &AlarmMonitor::refresh); m_timer->start();
}
void AlarmMonitor::setSession(QNetworkAccessManager* manager, const QUrl& baseUrl) {
    ++m_generation; m_pending = 0; m_network = manager; m_base = baseUrl;
    m_alarms->setRowCount(0); m_commands->setRowCount(0); refresh();
}
void AlarmMonitor::setGreenhouse(qint64 greenhouse) {
    ++m_generation; m_pending = 0; m_greenhouse = greenhouse;
    m_samples->setRowCount(0); m_alarms->setRowCount(0); m_commands->setRowCount(0); refresh();
}
void AlarmMonitor::showJudgements(const QJsonArray& items) {
    m_samples->setRowCount(0);
    for (const auto& v : items) { const auto r = v.toObject();
        append(m_samples, {value(r,"sample_id"),value(r,"sample_key"),value(r,"ingest_status"),value(r,"alarm_status")});
    }
    if (items.isEmpty()) append(m_samples, {"—", "—", QStringLiteral("本批无可用回执"), QStringLiteral("不可当成判定成功")});
    refresh();
}
void AlarmMonitor::refresh() {
    if (m_pending) return;
    if (!m_network || !m_base.isValid() || m_greenhouse <= 0) {
        m_status->setText(QStringLiteral("请由公共登录模块调用 setSession，并选择有效大棚。")); return;
    }
    m_failed = false; m_pending = 3; ++m_generation;
    m_status->setText(QStringLiteral("正在读取本棚业务记录…"));
    // pending、processing各一页，不能把已关闭事件混进活动报警。
    m_alarms->setRowCount(0); m_commands->setRowCount(0);
    read("/api/alarms", "pending", m_alarms, true);
    read("/api/alarms", "processing", m_alarms, true);
    read("/api/control", "list", m_commands, false);
}
void AlarmMonitor::read(const QString& path,const QString& action,QTableWidget* t,bool alarms) {
    QUrl url(m_base.toString().remove(QRegularExpression("/$")) + path);
    QUrlQuery query; query.addQueryItem("action","list"); query.addQueryItem(alarms?"greenhouseId":"greenhouse_id",QString::number(m_greenhouse));
    query.addQueryItem("size","50"); if(alarms)query.addQueryItem("state",action); url.setQuery(query);
    QNetworkRequest req(url); req.setTransferTimeout(10000);
    const quint64 generation=m_generation; auto* reply=m_network->get(req);
    connect(reply,&QNetworkReply::finished,this,[this,reply,t,alarms,generation](){
        const QByteArray bytes=reply->readAll(); const int status=reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        reply->deleteLater(); if(generation!=m_generation)return;
        const auto doc=QJsonDocument::fromJson(bytes); const auto root=doc.object();
        const auto data=root.value("data").toObject();
        if(status!=200||root.value("result_code").toInt(-1)!=0||!data.value("items").isArray()){
            m_failed=true; m_status->setText(status==401||status==403?QStringLiteral("公共会话未登录或已失效，请重新登录；不是零条业务记录。"):
                QStringLiteral("业务读取失败，请检查服务与数据库；不是零条业务记录。"));
        } else {
            for(const auto& v:data.value("items").toArray()){const auto r=v.toObject();
                if(alarms)append(t,{value(r,"id"),value(r,"metric_type"),value(r,"source"),value(r,"last_sample_value"),value(r,"status"),value(r,"first_sample_id")});
                else append(t,{value(r,"id"),value(r,"device_code"),value(r,"command_action"),value(r,"source"),value(r,"execution_mode"),value(r,"state"),value(r,"receipt_note"),value(r,"operator_name")});
            }
        }
        if(--m_pending==0){if(m_failed){m_alarms->setRowCount(0);m_commands->setRowCount(0);}else m_status->setText(QStringLiteral("业务记录已刷新。模拟回执与环境恢复分别核验，每30秒刷新。"));}
    });
}
