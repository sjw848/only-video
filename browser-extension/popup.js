const RULESET = "basic_filters";
const toggle = document.getElementById("toggle");
const status = document.getElementById("status");
const siteLabel = document.getElementById("site");
const siteStatus = document.getElementById("siteStatus");
const siteToggle = document.getElementById("siteToggle");
let currentHost = "";

async function isProtectionOn() {
  const enabled = await chrome.declarativeNetRequest.getEnabledRulesets();
  return enabled.includes(RULESET);
}
async function render() {
  const on = await isProtectionOn();
  toggle.textContent = on ? "켜짐" : "꺼짐";
  toggle.className = on ? "" : "secondary";
  status.textContent = on ? "광고·추적 차단 규칙이 적용 중입니다." : "보호 기능이 일시 중지되었습니다.";
  const data = await chrome.storage.local.get(["allowedHost"]);
  const allowed = data.allowedHost === currentHost && !!currentHost;
  siteStatus.textContent = allowed ? "이 사이트는 차단 예외입니다." : "차단 예외가 적용되지 않았습니다.";
  siteToggle.textContent = allowed ? "예외 해제" : "이 사이트 허용";
}
async function setSiteException(allow) {
  await chrome.declarativeNetRequest.updateDynamicRules({
    removeRuleIds:[10000],
    addRules: allow ? [{
      id:10000,
      priority:100,
      action:{type:"allow"},
      condition:{initiatorDomains:[currentHost],resourceTypes:["main_frame","sub_frame","script","image","stylesheet","xmlhttprequest","font","media","other","ping"]}
    }] : []
  });
  await chrome.storage.local.set({allowedHost:allow ? currentHost : ""});
  await render();
}
toggle.addEventListener("click", async () => {
  const on = await isProtectionOn();
  if (on) await chrome.declarativeNetRequest.updateEnabledRulesets({disableRulesetIds:[RULESET]});
  else await chrome.declarativeNetRequest.updateEnabledRulesets({enableRulesetIds:[RULESET]});
  await render();
});
siteToggle.addEventListener("click", async () => {
  const data = await chrome.storage.local.get(["allowedHost"]);
  await setSiteException(data.allowedHost !== currentHost);
});
(async () => {
  const [tab] = await chrome.tabs.query({active:true,currentWindow:true});
  try { currentHost = new URL(tab.url).hostname; } catch {}
  siteLabel.textContent = currentHost || "이 페이지에서는 사이트 정보를 확인할 수 없습니다.";
  siteToggle.disabled = !currentHost;
  await render();
})();