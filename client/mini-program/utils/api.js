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

function login(username, password) {
  return request('/user_center_servlet_action', 'POST', { username: username, password: password });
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
