// Run only against the short-lived NetworkTests server, with its generated password.
const { chromium } = require('playwright')
const assert = require('node:assert/strict')
const crypto = require('node:crypto')
const fs = require('node:fs')
const origin = 'https://127.0.0.1:' + process.argv[2]
const password = fs.readFileSync(0, 'utf8')
const directory = 'services/api/build/screens/'
fs.mkdirSync(directory, { recursive: true })

function totp(secret) {
    const bits = Array.from(secret, c => 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'.indexOf(c).toString(2).padStart(5, '0')).join('')
    const key = Buffer.from(bits.match(/.{8}/g).map(byte => parseInt(byte, 2)))
    const step = Buffer.alloc(8)
    step.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30000)))
    const hash = crypto.createHmac('sha1', key).update(step).digest()
    return String((hash.readUInt32BE(hash[19] & 15) & 0x7fffffff) % 1000000).padStart(6, '0')
}

async function check() {
    const browser = await chromium.launch({ executablePath: process.env.CHROMIUM,
        args: process.env.CHROMIUM_SINGLE_PROCESS ? ['--single-process'] : [] })
    try {
        const page = await browser.newPage({ ignoreHTTPSErrors: true, viewport: { width: 1340, height: 850 } })
        const errors = []
        page.on('pageerror', error => errors.push(error.message))
        page.on('console', message => { if (message.type() === 'error') errors.push(message.text()) })
        page.setDefaultTimeout(4000)
        async function shot(name) {
            await page.screenshot({ animations: 'disabled', path: directory + name + '.png', fullPage: true })
            assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false, name)
        }
        async function signIn(name) {
            await page.getByLabel('Username').fill(name)
            await page.getByLabel('Password').fill(password)
            await page.keyboard.press('Enter')
            const secret = await page.locator('.login code').textContent()
            await page.getByLabel('Six-digit code').fill(totp(secret))
            await page.keyboard.press('Enter')
            await page.getByText('I saved my codes').click()
            await page.locator('#stats .metric').first().waitFor()
            await page.getByText('Live', {exact:true}).waitFor()
        }
        await page.goto(origin + '/admin/')
        await page.getByLabel('Username').waitFor()
        await shot('sign-in')
        await signIn('Webowner')
        await shot('overview')
        const visit = async name => {
            await page.locator('nav').getByText(name, { exact: true }).click()
            await page.locator('#page .body').waitFor()
        }
        await visit('Games')
        await page.locator('summary').first().click()
        await shot('games')
        await page.getByText('Close game').click()
        await page.keyboard.press('Escape')
        await visit('Players')
        await shot('players')
        await page.getByRole('button', {name: 'Staff role', exact: true}).first().click()
        const appointment = page.getByRole('dialog')
        await appointment.getByLabel('Staff role').selectOption('moderator')
        await appointment.getByLabel('Ends at local time (optional)').fill('2099-12-31T23:59')
        await appointment.getByRole('checkbox').first().check()
        await shot('staff-scope')
        await page.keyboard.press('Escape')
        await page.getByText('Mute', {exact:true}).first().click()
        await shot('mute')
        await page.keyboard.press('Escape')
        await visit('Bans')
        await page.getByText('Add ban').click()
        const dialog = page.getByRole('dialog')
        await dialog.getByLabel('Target').selectOption('ip')
        await dialog.getByLabel('Value').fill('192.0.2.88')
        await dialog.getByLabel('Reason').fill('Repeated <b>spam</b>')
        await dialog.getByRole('button', {name: 'Add ban'}).click()
        await page.getByText('Repeated <b>spam</b>', {exact: true}).waitFor()
        assert.equal(await page.locator('td b').count(), 0)
        await page.getByText('Lift ban', {exact: true}).click()
        await dialog.getByLabel('Reason').fill('Appeal accepted')
        await dialog.getByRole('button', {name: 'Lift ban'}).click()
        await page.getByText('Lifted', {exact: true}).waitFor()
        await shot('bans')
        const literal = 'City · Session 2 · <b>hello</b> & <img src=x>'
        await page.route('**/admin/api/reports*', route => route.fulfill({json: {items: [{
            id: 'demo', status: 'PENDING', room: '', issuedAt: new Date().toISOString(), reason: 'Spam',
            reporter: 2, subject: 3, evidence: [{description: literal, digest: 'ab'.repeat(32), time: Date.now()}]
        }]}}))
        await visit('Reports')
        await page.getByText('Chat and evidence (1)').click()
        assert.equal(await page.locator('#page bdi').textContent(), literal)
        assert.equal(await page.locator('#page bdi *').count(), 0)
        await page.unroute('**/admin/api/reports*')
        await visit('Log')
        await visit('Live chat')
        await visit('Settings')
        await page.getByLabel('Message of the day').fill('Welcome <b>friends</b>')
        await page.getByText('Save settings').click()
        await page.getByText('Settings saved.').waitFor()
        await page.setViewportSize({width: 390, height: 844})
        await shot('settings-phone')
        await page.getByLabel('Message of the day').fill('')
        await Promise.all([page.waitForResponse(r => r.url().endsWith('/settings') && r.request().method() === 'PATCH'),
            page.getByText('Save settings').click()])
        await visit('Overview')
        await shot('overview-phone')
        await visit('Players')
        await shot('players-phone')
        await Promise.all([page.waitForResponse(r => r.url().endsWith('/admin/csrf') && r.ok()),
            page.getByText('Sign out').click()])
        await signIn('Watcher')
        assert.equal(await page.locator('nav button').count(), 5)
        await visit('Players')
        assert.equal(await page.locator('td button').count(), 0)
        await shot('viewer-phone')
        assert.deepEqual(errors, [])
        // Close the live event stream before stopping Chromium.
        await page.close()
    } finally {
        await browser.close()
    }
}
check().catch(error => {
    // Keep form values and login material out of test output.
    const lines = String(error.stack).match(/browser\.cjs:\d+/g) || []
    console.error(error.name, ...lines)
    process.exitCode = 1
})
