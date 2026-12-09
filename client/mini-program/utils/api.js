const BASE_KEY = 'baseUrl';
const COOKIE_KEY = 'cookie';

function baseUrl() {
  return wx.getStorageSync(BASE_KEY) || 'http://127.0.0.1:8080/greenhouse_system';
}

function setBaseUrl(url) {
  wx.setStorageSync(BASE_KEY, url.replace(/\/+$/, ''));
}

function cookie() {
  return wx.getStorageSync(COOKIE_KEY) || '';
}

function clearSession() {
  wx.removeStorageSync(COOKIE_KEY);
}

function request(path, method, data) {
  return new Promise(function (resolve, reject) {
    const header = { 'Content-Type': 'application/x-www-form-urlencoded' };
    const c = cookie();
    if (c) { header.Cookie = c; }
    wx.request({
      url: baseUrl() + path,
      method: method || 'GET',
      data: data || {},
      header: header,
      success: function (res) {
        const raw = res.header && (res.header['Set-Cookie'] || res.header['set-cookie']);
        if (raw) {
          wx.setStorageSync(COOKIE_KEY, String(raw).split(';')[0]);
        }
        const body = res.data;
        if (res.statusCode === 200 && body && body.result_code === 0) {
          resolve(body.data);
        } else if (res.statusCode === 401) {
          clearSession();
          reject(new Error('登录已失效，请重新登录'));
        } else {
          reject(new Error((body && body.result_msg) || ('HTTP ' + res.statusCode)));
        }
      },
      fail: function (err) {
        reject(new Error(err.errMsg || '网络请求失败'));
      }
    });
  });
}

function query(params) {
  const parts = [];
  Object.keys(params || {}).forEach(function (k) {
    const v = params[k];
    if (v !== '' && v !== null && v !== undefined) {
      parts.push(encodeURIComponent(k) + '=' + encodeURIComponent(v));
    }
  });
  return parts.length ? '&' + parts.join('&') : '';
}

// 登录接口会 302 跳到首页，响应是 HTML 而不是 JSON，不能按 result_code 判断；
// 这里先提交表单，再用一次需要登录的查询确认会话是否真的建立。
function login(username, password) {
  return new Promise(function (resolve, reject) {
    const header = { 'Content-Type': 'application/x-www-form-urlencoded' };
    const c = cookie();
    if (c) { header.Cookie = c; }
    wx.request({
      url: baseUrl() + '/user_center_servlet_action',
      method: 'POST',
      data: { username: username, password: password },
      header: header,
      success: function (res) {
        const raw = res.header && (res.header['Set-Cookie'] || res.header['set-cookie']);
        if (raw) { wx.setStorageSync(COOKIE_KEY, String(raw).split(';')[0]); }
        // 用环境上下文接口确认会话有效
        request('/api/environment?action=context', 'GET', {}).then(function () {
          resolve({ ok: true, status: res.statusCode });
        }).catch(function () {
          clearSession();
          reject(new Error('账号或密码不正确，或服务地址不可达'));
        });
      },
      fail: function (err) {
        reject(new Error(err.errMsg || '网络请求失败'));
      }
    });
  });
}

function env(action, params) {
  return request('/api/environment?action=' + action + query(params), 'GET', {});
}

function weather(action, params) {
  return request('/api/weather?action=' + action + query(params), 'GET', {});
}

module.exports = {
  baseUrl: baseUrl,
  setBaseUrl: setBaseUrl,
  clearSession: clearSession,
  cookie: cookie,
  login: login,
  env: env,
  weather: weather
};
