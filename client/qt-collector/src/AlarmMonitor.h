#pragma once
#include <QWidget>
#include <QUrl>
#include <QJsonArray>
#include <QPointer>
class QNetworkAccessManager;
class QTableWidget;
class QLabel;
class QTimer;

// 只读报警面板。登录模块把自己的网络管理器传进来，共用同一Cookie会话。
class AlarmMonitor : public QWidget {
    Q_OBJECT
public:
    explicit AlarmMonitor(QWidget* parent = nullptr);
    void setSession(QNetworkAccessManager* manager, const QUrl& baseUrl);
    void setGreenhouse(qint64 greenhouse);
    void showJudgements(const QJsonArray& items);
public slots:
    void refresh();
private:
    void read(const QString& path, const QString& action, QTableWidget* table, bool alarms);
    QPointer<QNetworkAccessManager> m_network;
    QUrl m_base;
    qint64 m_greenhouse = 0;
    quint64 m_generation = 0;
    int m_pending = 0;
    bool m_failed = false;
    QTableWidget* m_samples;
    QTableWidget* m_alarms;
    QTableWidget* m_commands;
    QLabel* m_status;
    QTimer* m_timer;
};
