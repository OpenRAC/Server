// Keep dynamic content in DOM text nodes, including the audit trail and evidence.
type Child = Node | string | number | undefined | false
type Field = HTMLInputElement | HTMLSelectElement
type Choice = [string, string]
type Page<T> = { items: T[], nextCursor?: string }
type AccountId = number | string
type Principal = { account: { id: AccountId, username: string }, permissions: string[], role: string }
type ServerInfo = { id: number, official: boolean, capabilities: number, scope: string, name: string, region: string, adminActions: boolean, players: number, rooms: number, version: string }
type Player = {
    account: AccountId, handle: string, name: string, serverName?: string, since: string, room?: string, adminActions?: boolean,
    scope?: string, rtt: number, platform?: string, input?: string, away: boolean
}
type Room = {
    id: string, name: string, code: string, state: string, mapName: string, modeName: string, serverName: string,
    adminActions: boolean, members: Player[], settings: { capacity: number }
}
type Reading = {
    games: number, players: number, servers: number, online: boolean,
    traffic: { incoming: number, outgoing: number, speakers: string[], local: boolean, udp: boolean }
}
type ReportRow = {
    id: string, status: string, issuedAt: string, subject: AccountId, reporter: AccountId, subjectSession: number,
    reporterSession: number, room: string, reason: string, evidence: { description: string, time: number, digest: string }[]
}
type Ban = { id: string, reason: string, target: string, value: string, issuedAt: string, expiresAt?: string, revokedAt?: string }
type ListSource = { issuer: string, entries: number, status: string, lastSuccess?: string, publicKey: string }
type LogRow = { time: string, actor: string, action: string, target: string, reason: string, result: string }
type Settings = { motd: string, maintenance: boolean, maintenanceMessage: string, signupsOpen: boolean, limits: { maxPlayers: number, maxRooms: number } }
type Line = { name: string, room: string, channel: number, text: string }
type View = 'Overview' | 'Games' | 'Players' | 'Reports' | 'Bans' | 'Log' | 'Live chat' | 'Settings'

const page = document.querySelector<HTMLElement>('#page')!
const notice = document.querySelector<HTMLElement>('#notice')!
const account = document.querySelector<HTMLElement>('#account')!
const nav = document.querySelector('nav')!
const modal = document.querySelector('dialog')!
let csrf = ''
let me: Principal | undefined
let view: View = 'Overview'
let revision = 0
let stream: EventSource | undefined
let reading: Reading | undefined
let refreshTimer: number | undefined
let background = false

function el<K extends keyof HTMLElementTagNameMap>(tag: K, ...children: Child[]): HTMLElementTagNameMap[K] {
    const item = document.createElement(tag)
    for (const child of children) {
        if (child !== undefined && child !== false) item.append(child instanceof Node ? child : String(child))
    }
    return item
}

function block(name: string, ...children: Child[]) {
    const item = el('div', ...children)
    item.className = name
    return item
}

function button(text: string, click: () => void, style = '') {
    const control = el('button', text)
    control.type = 'button'
    control.className = style
    control.onclick = click
    return control
}

function label(text: string, field: Field) {
    field.name = text
    return field instanceof HTMLInputElement && field.type === 'checkbox' ? el('label', field, text) : el('label', text, field)
}

function input(limit: number, type = 'text', value = '') {
    const field = el('input')
    field.type = type
    field.maxLength = limit
    field.value = value
    field.required = true
    return field
}

function select(options: Choice[]) {
    const field = el('select')
    for (const [value, name] of options) field.add(new Option(name, value))
    return field
}

function title(text: string) {
    if (text.toLowerCase() === 'ip') return 'IP address'
    if (text.toLowerCase() === 'ip_prefix') return 'IP prefix'
    const lower = text.replaceAll('_', ' ').toLowerCase()
    return lower.slice(0, 1).toUpperCase() + lower.slice(1)
}

const when = (date: string | number) => new Date(date).toLocaleString([], { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' })
const can = (permission: string) => me?.permissions.includes(permission) === true
const errorText = (error: unknown) => error instanceof Error ? error.message : 'Request failed. Try again.'

function say(message = '', error = false) {
    notice.textContent = message
    notice.className = error ? 'error' : ''
}

async function request<T>(path: string, body?: object, method = body ? 'POST' : 'GET'): Promise<T> {
    const result = await fetch('/admin/api/' + path, {
        method, headers: body ? { 'Content-Type': 'application/json', 'X-OpenRAC-Admin': '1', 'X-CSRF-Token': csrf } : background ? { 'X-OpenRAC-Background': '1' } : {},
        body: body && JSON.stringify(body), cache: 'no-store', redirect: 'error'
    })
    const data = await result.json()
    if (!result.ok) {
        if (result.status === 401 && me) login('Session ended. Sign in again.')
        throw new Error(data.error?.message || 'Check the connection and try again.')
    }
    return data
}

// Native forms handle keyboard submission and field validation.
function form(submit: string, children: Child[], run: () => Promise<void>, danger = false) {
    const action = el('button', submit)
    action.type = 'submit'
    action.className = danger ? 'danger' : 'primary'
    const error = block('error')
    error.setAttribute('role', 'alert')
    const controls = block('actions', action)
    const ui = el('form', ...children, error, controls)
    ui.onsubmit = async event => {
        event.preventDefault()
        if (action.disabled) return
        action.disabled = true
        error.textContent = ''
        try {
            await run()
        } catch (problem) {
            error.textContent = errorText(problem)
        } finally {
            action.disabled = false
        }
    }
    return ui
}

function clearPanel() {
    revision++
    background = false
    clearTimeout(refreshTimer)
    stream?.close()
    stream = undefined
    reading = undefined
    me = undefined
    modal.close()
    modal.replaceChildren()
    nav.hidden = true
    nav.replaceChildren()
    account.replaceChildren()
    document.title = 'Sign in · OpenRAC'
    page.replaceChildren()
}

function login(message = '') {
    clearPanel()
    const username = input(16)
    username.autocomplete = 'username'
    const password = input(72, 'password')
    password.autocomplete = 'current-password'
    const body = form('Continue', [label('Username', username), label('Password', password)], async () => {
        const data = await request<{challenge: string, provisioningUri?: string}>('auth/login', { username: username.value, password: password.value })
        password.value = ''
        say()
        factor(data.challenge, data.provisioningUri)
    })
    page.replaceChildren(block('login', el('h1', 'Admin sign in'), el('p', 'Use your account name and website password. Existing operator passwords still work.'), body))
    say(message, true)
    username.focus()
}

function factor(challenge: string, uri?: string) {
    const code = input(26)
    code.autocomplete = 'one-time-code'
    if (uri) code.inputMode = 'numeric'
    const panel = block('login', el('h1', uri ? 'Set up your authenticator' : 'Verify sign in'))
    if (uri) panel.append(el('p', 'Add this key to your authenticator as a time-based code. Keep it private.'),
        el('code', new URL(uri).searchParams.get('secret') || ''))
    const body = form('Sign in', [label(uri ? 'Six-digit code' : 'Authenticator or recovery code', code)], async () => {
        try {
            const data = await request<{csrf: string, recoveryCodes: string[]}>('auth/totp' + (uri ? '/setup' : ''),
                { challenge, code: code.value.trim().toUpperCase() })
            csrf = data.csrf
            if (!data.recoveryCodes.length) return await openPanel()
            const codes = block('codes', ...data.recoveryCodes.map(value => el('code', value)))
            page.replaceChildren(block('login', el('h1', 'Save your recovery codes'), el('p', 'Keep these offline. Each code works once.'),
                codes, button('I saved my codes', () => void openPanel(), 'primary')))
        } catch (problem) {
            login(errorText(problem) + ' Start again.')
        }
    })
    panel.append(body, button('Back to sign in', () => login(), 'quiet'))
    page.replaceChildren(panel)
    code.focus()
}

async function start() {
    try {
        const result = await fetch('/admin/csrf', { cache: 'no-store', redirect: 'error' })
        if (!result.ok) throw new Error('Could not start a secure session.')
        const session = await result.json()
        csrf = session.csrf
        if (session.signedIn) await openPanel()
        else login()
    } catch (problem) {
        page.replaceChildren(el('p', errorText(problem)), button('Retry', () => void start()))
    }
}

const icons: Record<View, string> = {
    Overview: 'M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z',
    Games: 'M7 6h10q3 0 4 6l1 6q-1 4-6-2H8q-5 6-6 2l1-6q1-6 4-6 M6 11h4m-2-2v4m7-1h.4M18 10h.4',
    Players: 'M14 7a4 4 0 1 1-8 0 4 4 0 1 1 8 0 M3 21v-2a7 5 0 0 1 14 0v2 M18 4q6 4 0 7 M19 15q3 1 3 6',
    Reports: 'M5 22V3h9l1 2h5v10h-5l-1-2H5',
    Bans: 'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0 M5 5l14 14',
    Log: 'M6 3h12v18H6z M9 8h6m-6 4h6m-6 4h4',
    'Live chat': 'M3 4h18v13H9l-6 4z M7 9h10M7 13h6',
    Settings: 'M3 6h4m4 0h10M3 12h11m4 0h3M3 18h4m4 0h10 M7 4h4v4H7z M14 10h4v4h-4z M7 16h4v4H7z'
}

function icon(name: View) {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg')
    const path = document.createElementNS(svg.namespaceURI, 'path')
    svg.setAttribute('viewBox', '0 0 24 24')
    svg.setAttribute('aria-hidden', 'true')
    path.setAttribute('d', icons[name])
    svg.append(path)
    return svg
}

async function openPanel() {
    try {
        me = await request<Principal>('auth/me')
        const signOut = button('Sign out', async () => {
            try {
                stream?.close()
                stream = undefined
                await request('auth/logout', {})
                clearPanel()
                await start()
            } catch (problem) {
                if (me) connect()
                say(errorText(problem), true)
            }
        }, 'quiet')
        account.replaceChildren(block('who', el('strong', me.account.username), el('small', title(me.role))), signOut)
        nav.hidden = false
        for (const name of Object.keys(icons) as View[]) {
            if (name === 'Reports' && !can('KICK') || name === 'Settings' && !can('SETTINGS') || name === 'Live chat' && !can('LIVE_CHAT')) continue
            const item = button(name, () => go(name))
            item.prepend(icon(name))
            nav.append(item)
        }
        go('Overview')
    } catch (problem) { login(errorText(problem)) }
}

function connect() {
    stream?.close()
    const source = new EventSource('/admin/api/events/stream' + (view === 'Live chat' && can('LIVE_CHAT') ? '?chat=true' : ''))
    stream = source
    source.addEventListener('PULSE', event => {
        if (source !== stream) return
        reading = JSON.parse(event.data)
        paint()
    })
    source.addEventListener('CHAT', event => {
        if (source !== stream || view !== 'Live chat') return
        const line: Line = JSON.parse(event.data)
        const list = document.querySelector('#messages')
        if (!list) return
        list.querySelector('p')?.remove()
        list.prepend(block('message', el('small', new Date().toLocaleTimeString() + ' · ' + ['City', 'Game', 'Team'][line.channel] + ' ' + line.room),
            el('strong', line.name), el('span', line.text)))
        while (list.childElementCount > 80) list.lastElementChild?.remove()
    })
    for (const event of ['JOIN', 'LEAVE', 'ROOM', 'DISCONNECT', 'ADMIN_ACTION']) source.addEventListener(event, () => {
        if (source !== stream || !['Games', 'Players', 'Overview'].includes(view) || refreshTimer) return
        refreshTimer = window.setTimeout(() => {
            refreshTimer = undefined
            if (!modal.open && !page.querySelector('details[open]') && !page.querySelector('button:focus, summary:focus')) void render(false)
        }, 1200)
    })
    source.addEventListener('EXPIRED', () => {
        if (source === stream) login('Session ended. Sign in again.')
    })
    source.onerror = () => {
        if (source !== stream) return
        reading = undefined
        paint()
        if (source.readyState === EventSource.CLOSED) login('Stream ended. Sign in again.')
    }
}

function paint() {
    const status = document.querySelector('#status')
    if (status) {
        status.textContent = !reading ? 'Connecting…' : reading.online ? 'Live' : 'Hub offline'
        status.className = reading?.online ? 'live' : 'waiting'
    }
    const traffic = reading?.traffic
    const emptyChat = document.querySelector('#messages p')
    if (emptyChat) emptyChat.textContent = traffic && !traffic.local ? 'Live chat requires the combined server.' : 'Waiting for new messages…'
    const speakers = document.querySelector('#speakers')
    if (speakers) speakers.replaceChildren(...(!traffic?.local ? ['Local voice unavailable'] :
        traffic.speakers.length ? traffic.speakers.map(name => el('strong', name)) : ['Nobody is talking']))
    const rate = (value: number) => (value * 0.008).toLocaleString([], { maximumFractionDigits: 1 }) + ' kb/s'
    const stats = document.querySelector('#stats')
    if (stats) {
        const figures = (name: string, value?: string | number) => block('metric', el('span', name), el('strong', value ?? '…'))
        const transport = traffic?.udp ? '' : ' TCP'
        stats.replaceChildren(figures('Players', reading?.players), figures('Games', reading?.games),
            figures('In' + transport, traffic?.local ? rate(traffic.incoming) : 'N/A'),
            figures('Out' + transport, traffic?.local ? rate(traffic.outgoing) : 'N/A'))
    }
}

function section(id: string, ...items: Child[]) {
    const item = el('section', ...items)
    item.id = id
    return item
}

function voice() {
    return block('voice', el('h2', 'Talking now'), section('speakers'))
}

function table(headers: string[], rows: Child[][], empty: string) {
    if (!rows.length) return block('empty', empty)
    const body = el('tbody')
    for (const row of rows) {
        const cells = row.map((value, index) => {
            const cell = el('td', value)
            cell.dataset.label = headers[index]
            return cell
        })
        body.append(el('tr', ...cells))
    }
    return el('table', el('thead', el('tr', ...headers.map(text => el('th', text)))), body)
}

function pair(first: string, second?: string) {
    return block('pair', el('strong', first), second && el('small', second))
}

const pages = { main: [''], admins: [''], roles: [''], lists: [''], broadcasts: [''] }
function paged<T>(data: Page<T>, grid: Node, cursors = pages.main) {
    const pager = block('actions')
    if (cursors.length > 1) pager.append(button('Previous', () => { cursors.pop(); void render() }))
    if (data.nextCursor) pager.append(button('Next', () => { cursors.push(data.nextCursor!); void render() }))
    return block('results', grid, pager)
}

function query(cursors = pages.main) {
    return '?limit=25&cursor=' + encodeURIComponent(cursors[cursors.length - 1])
}

function go(next: View) {
    clearTimeout(refreshTimer)
    refreshTimer = undefined
    const changeStream = !stream || (view === 'Live chat') !== (next === 'Live chat')
    view = next
    if (changeStream) connect()
    for (const cursors of Object.values(pages)) cursors.splice(1)
    say()
    for (const item of nav.querySelectorAll('button')) {
        if (item.textContent === next) item.setAttribute('aria-current', 'page')
        else item.removeAttribute('aria-current')
    }
    document.title = next + ' · OpenRAC'
    void render()
}

async function render(focus = true) {
    const id = ++revision
    const heading = el('h1', view)
    heading.tabIndex = -1
    const status = el('span')
    status.id = 'status'
    const bar = block('title', heading, status, button('Refresh', () => void render(), 'quiet'))
    const result = block('body')
    if (focus) {
        page.replaceChildren(bar, el('p', 'Loading…'))
        heading.focus()
    }
    try {
        background = !focus
        await views[view](result)
        if (id !== revision) return
        page.replaceChildren(bar, result)
        if (focus) heading.focus()
        paint()
    } catch (problem) {
        if (id === revision) page.replaceChildren(bar, block('error', errorText(problem)))
    } finally {
        if (id === revision) background = false
    }
}

// Destructive actions keep the target on screen until the server confirms.
function confirmAction(name: string, target: string, path: string, fields: Child[] = [], payload: () => object = () => ({}),
    method = 'POST', reason = true, danger = true) {
    const why = input(512)
    if (reason) fields.push(label('Reason', why))
    const heading = el('h2', name)
    heading.id = 'action-name'
    const ui = form(name, fields, async () => {
        const details = payload()
        await request(path, reason ? { ...details, reason: why.value.trim() } : details, method)
        modal.close()
        say(name + ' confirmed.')
        await render()
    }, danger)
    ui.querySelector('.actions')!.prepend(button('Cancel', () => modal.close()))
    modal.replaceChildren(heading, el('p', target), ui)
    modal.showModal()
}

function duration(allowPermanent: boolean) {
    const options: Choice[] = [['300', '5 minutes'], ['3600', '1 hour'], ['86400', '1 day'], ['604800', '7 days']]
    if (!allowPermanent || can('BAN_PERMANENT')) options.push(['2592000', '30 days'], ['31536000', '1 year'])
    if (allowPermanent && can('BAN_PERMANENT')) options.push(['0', 'Permanent'])
    const field = select(options)
    field.value = allowPermanent ? '86400' : '3600'
    return field
}

function ban(player?: Player) {
    const types: Choice[] = [['account', 'Account ID'], ['player_key', 'Player key'], ['ip', 'IP address']]
    if (can('PERSONAL_DATA')) types.push(['device', 'Device'])
    if (can('MANAGE_ADMINS')) types.push(['ip_prefix', 'IP prefix'])
    const type = select(types)
    const value = input(64, 'text', player?.handle)
    const length = duration(true)
    confirmAction('Add ban', player ? player.name + ' · Account ' + player.handle : 'Applies across managed servers.', 'bans',
        [!player && label('Target', type), !player && label('Value', value), label('Length', length)],
        () => ({ target: type.value, value: value.value.trim(), ...(length.value === '0' ? { permanent: true } : { duration: Number(length.value) }) }))
}

function mute(player: Player) {
    const length = duration(false)
    const channel = select([['chat', 'Text chat'], ['voice', 'Voice'], ['both', 'Text and voice']])
    confirmAction('Mute', player.name, 'players/' + player.handle + '/mute',
        [label('Channel', channel), label('Length', length)], () => ({
            chat: channel.value !== 'voice', voice: channel.value !== 'chat', duration: Number(length.value)
        }))
}

function buttons(...items: Child[]) {
    return items.some(Boolean) ? block('actions', ...items) : undefined
}

function kick(player: Player) {
    return can('KICK') && player.account !== me?.account.id && !!player.room && !!player.adminActions &&
        button('Kick', () => confirmAction('Kick', player.name + ' · ' + player.room, 'rooms/' + player.room + '/members/' + player.handle + '/kick'))
}

async function staff(player: Player) {
    const roles: Choice[] = [['viewer', 'Viewer'], ['moderator', 'Moderator']]
    if (can('MANAGE_ADMINS')) roles.push(['admin', 'Admin'], ['owner', 'Owner'])
    const role = select(roles)
    const end = input(32, 'datetime-local')
    end.required = false
    const fields: Child[] = [label('Staff role', role), label('Ends at local time (optional)', end)]
    const picked = new Map<string, HTMLInputElement>()
    try {
        let cursor = ''
        do {
            const page: Page<ServerInfo> = await request('servers?limit=100' + (cursor ? '&cursor=' + encodeURIComponent(cursor) : ''))
            for (const server of page.items) {
                if (!server.official || !(server.capabilities & 4) || picked.has(server.scope)) continue
                const choice = toggle(false)
                picked.set(server.scope, choice)
                fields.push(label((server.name || 'Server #' + server.id) + ' · ' + server.region, choice))
            }
            cursor = page.nextCursor ?? ''
        } while (cursor)
    } catch (error) {
        say(String(error))
        return
    }
    fields.splice(2, 0, el('p', 'Leave all servers unchecked for every official server. Saving replaces any previous scope and end date.'))
    confirmAction('Set staff role', player.name, 'admins', fields, () => ({
        account: player.account, role: role.value,
        scopes: Array.from(picked).filter(([, control]) => control.checked).map(([scope]) => scope),
        expiresAt: end.value ? new Date(end.value).toISOString() : undefined
    }), 'POST', false)
}

function gameRole(player: Player) {
    const role = select([['player', 'Player'], ['moderator', 'Moderator'], ['admin', 'Admin'], ['owner', 'Owner']])
    confirmAction('Set game role', player.name + ' · ' + player.serverName, 'server-roles', [label('Role on this server', role)],
        () => ({ account: player.handle, scope: player.scope, role: role.value }), 'POST', false)
}

function elapsed(date: string) {
    const minutes = Math.max(0, Math.floor((Date.now() - Date.parse(date)) / 60000))
    return minutes < 60 ? minutes + ' min' : Math.floor(minutes / 60) + ' h ' + minutes % 60 + ' min'
}

function actions(player: Player) {
    if (player.account === me?.account.id) return 'You'
    const registered = !!player.account
    return buttons(kick(player), registered && can('MUTE') && button('Mute', () => mute(player)),
        registered && can('BAN') && button('Ban', () => ban(player)),
        registered && can('MANAGE_MODERATORS') && button('Staff role', () => staff(player)),
        registered && !!player.scope && !!player.adminActions && can('MANAGE_ADMINS') && button('Game role', () => gameRole(player)))
}

async function players(target: HTMLElement) {
    const data = await request<Page<Player>>('sessions/live' + query())
    const columns = ['Player', 'Ping', 'Platform', 'Input', 'Party', 'Online']
    if (can('KICK')) columns.push('Actions')
    target.append(paged(data, table(columns, data.items.map(p => {
        const row: Child[] = [pair(p.name, p.account ? '#' + p.handle : 'Guest'), p.rtt >= 0 ? p.rtt + ' ms' : 'Unknown',
            p.platform || 'Unknown', p.input || 'Unknown', pair(p.room?.split('-')[1] || 'Lobby', p.serverName || 'Hub'), elapsed(p.since)]
        if (can('KICK')) row.push(actions(p))
        return row
    }), 'No players online.')))
    if (can('MANAGE_MODERATORS')) {
        const access = await request<Page<{username: string, account: AccountId, role: string, scopes: string[], expiresAt?: string}>>('admins' + query(pages.admins))
        target.append(el('h2', 'Staff access'), paged(access, table(['Operator', 'Role', 'Scope', 'Ends', 'Actions'], access.items.map(user => [
            user.username, title(user.role), user.scopes.length ? user.scopes.map(s => s.slice(0, 8)).join(', ') : 'All',
            user.expiresAt ? when(user.expiresAt) : 'Permanent', user.account !== me?.account.id && (can('MANAGE_ADMINS') || !['admin', 'owner'].includes(user.role)) &&
            button('Revoke', () => confirmAction('Revoke staff access', user.username, 'admins', [], () => ({account: user.account}), 'DELETE', false))
        ]), 'No operators on this page.'), pages.admins))
    }
    if (can('MANAGE_ADMINS')) {
        const grants = await request<Page<{scope: string, account: AccountId, role: string}>>('server-roles' + query(pages.roles))
        target.append(el('h2', 'Game roles'), paged(grants, table(['Account', 'Server key', 'Role', 'Actions'], grants.items.map(grant => [
            '#' + grant.account, el('code', grant.scope), title(grant.role), grant.account !== me?.account.id &&
            button('Revoke', () => confirmAction('Remove game role', 'Account ' + grant.account, 'server-roles', [],
                () => ({account: grant.account, scope: grant.scope, role: 'player'}), 'POST', false))
        ]), 'No game roles on this page.'), pages.roles))
    }
}

function broadcast(server: ServerInfo) {
    const message = input(256)
    const kind = select([['INFO', 'Info'], ['WARNING', 'Warning'], ['MAINTENANCE', 'Maintenance']])
    confirmAction('Broadcast', 'Everyone on ' + (server.name || server.region) + ' will see this message.', 'servers/' + server.id + '/notice',
        [label('Notice type', kind), label('Message', message)], () => ({ kind: kind.value, text: message.value.trim() }), 'POST', false, false)
}

function roomGrid(rooms: Room[], manage: boolean) {
    const headers = ['Game', 'Map', 'State', 'Players']
    if (manage && can('CLOSE_ROOM')) headers.push('Actions')
    return table(headers, rooms.map(room => {
        const size = room.members.length + ' / ' + room.settings.capacity
        const members = el('details', el('summary', size + ' players'))
        for (const player of room.members) members.append(block('member', player.name, player.away ? 'Away' : kick(player)))
        const row: Child[] = [pair(room.name, room.serverName + ' · ' + room.code), pair(room.mapName || 'Not selected', room.modeName),
            title(room.state), manage && room.members.length ? members : size]
        if (manage && can('CLOSE_ROOM')) row.push(room.adminActions && button('Close game', () =>
            confirmAction('Close game', room.name + ' · ' + room.code, 'rooms/' + room.id + '/close')))
        return row
    }), 'No open games.')
}

async function games(target: HTMLElement) {
    const data = await request<Page<Room>>('rooms' + query())
    if (can('NOTICE')) {
        const servers = await request<Page<ServerInfo>>('servers' + query(pages.broadcasts))
        const controls = block('actions')
        for (const server of servers.items.filter(server => server.adminActions))
            controls.append(button('Broadcast to ' + (server.name || server.region), () => broadcast(server), 'primary'))
        target.append(paged(servers, controls, pages.broadcasts))
    }
    target.append(paged(data, roomGrid(data.items, true)))
}

async function overview(target: HTMLElement) {
    target.append(section('stats'), voice())
    const [servers, rooms] = await Promise.all([request<Page<ServerInfo>>('servers' + query()), request<Page<Room>>('rooms?limit=6')])
    target.append(block('line', el('h2', 'Open games'), button('All games', () => go('Games'), 'quiet')), roomGrid(rooms.items, false),
        el('h2', 'Servers'), paged(servers, table(['Server', 'Region', 'Players', 'Games', 'Access'], servers.items.map(server => [
            pair(server.name || server.region, 'v' + server.version), server.region, server.players, server.rooms,
            server.adminActions ? 'Managed' : 'Read only'
        ]), 'Waiting for a server to register.')))
}

async function reports(target: HTMLElement) {
    const data = await request<Page<ReportRow>>('reports' + query())
    target.append(paged(data, table(['Received', 'Report', 'Evidence', 'Decision'], data.items.map(row => {
        const proofs = el('details', el('summary', 'Chat and evidence (' + row.evidence.length + ')'))
        for (const item of row.evidence) {
            const line = el('bdi')
            line.textContent = item.description
            proofs.append(el('p', line, el('br'), el('small', when(item.time))), el('code', item.digest))
        }
        const subject = row.subject ? '#' + row.subject : 'Guest ' + row.subjectSession
        const by = row.reporter ? '#' + row.reporter : 'Guest ' + row.reporterSession
        const decide = (action: string) => button(title(action), () => confirmAction(title(action) + ' report',
            subject + ' · ' + row.reason + '. This records a decision. Apply any ban separately.',
            'reports/' + row.id + '/review', [], () => ({decision: action})))
        const involved = row.subject === me?.account.id || row.reporter === me?.account.id
        return [pair(when(row.issuedAt), row.room || 'Lobby'), pair(subject + ' · ' + row.reason, 'From ' + by),
            row.evidence.length ? proofs : 'No evidence', row.status !== 'PENDING' ? (row.status === 'REPORT_ACCEPT' ? 'Accepted' : 'Dismissed') :
                !can('PERSONAL_DATA') ? 'Pending' : involved ? 'Needs another admin' : buttons(decide('accept'), decide('dismiss'))]
    }), 'No reports in the last 90 days.')))
}

function subscribeList() {
    const issuer = input(64)
    issuer.pattern = '[a-z][a-z0-9_\\-]{0,63}'
    const url = input(1024, 'url')
    const key = input(64)
    key.pattern = '[a-f0-9]{64}'
    confirmAction('Subscribe', 'Check the publisher key before adding this list.', 'ban-lists',
        [label('Issuer', issuer), label('HTTPS address', url), label('Public key (64 hex digits)', key)],
        () => ({issuer: issuer.value, url: url.value, publicKey: key.value}))
}

async function bans(target: HTMLElement) {
    const [data, lists] = await Promise.all([request<Page<Ban>>('bans' + query()), request<Page<ListSource>>('ban-lists' + query(pages.lists))])
    if (can('BAN')) target.append(button('Add ban', () => ban(), 'primary'))
    target.append(paged(data, table(['Target', 'Reason', 'Issued', 'Until', 'Status'], data.items.map(row => {
        const expired = !!row.expiresAt && Date.parse(row.expiresAt) <= Date.now()
        const long = !row.expiresAt || Date.parse(row.expiresAt) - Date.parse(row.issuedAt) > 604800000
        const lift = can('BAN') && (!long || can('BAN_PERMANENT'))
        return [pair(row.value, title(row.target)), row.reason, when(row.issuedAt), row.expiresAt ? when(row.expiresAt) : 'Permanent',
            row.revokedAt ? 'Lifted' : expired ? 'Expired' : lift ? button('Lift ban', () =>
                confirmAction('Lift ban', row.value + ' · ' + row.reason, 'bans/' + row.id, [], () => ({}), 'DELETE')) : 'Active']
    }), 'No bans on record.')))
    target.append(block('line', el('h2', 'Subscribed lists'), can('SETTINGS') && button('Subscribe', subscribeList)),
        paged(lists, table(['Publisher', 'Entries', 'Last update', 'State', ''], lists.items.map(list => [
            pair(list.issuer, list.publicKey), list.entries, list.lastSuccess ? when(list.lastSuccess) : 'Never', title(list.status),
            can('SETTINGS') && button('Unsubscribe', () => confirmAction('Unsubscribe', list.issuer, 'ban-lists/' + encodeURIComponent(list.issuer),
                [], () => ({}), 'DELETE'))
        ]), 'No subscribed lists.'), pages.lists))
}

async function log(target: HTMLElement) {
    const data = await request<Page<LogRow>>('audit' + query())
    target.append(paged(data, table(['Time', 'Actor', 'Action', 'Target', 'Reason', 'Result'], data.items.map(row =>
        [when(row.time), row.actor, title(row.action), row.target, row.reason, row.result]), 'No admin actions yet.')))
}

async function live(target: HTMLElement) {
    const messages = section('messages', el('p', 'Waiting for new messages…'))
    messages.setAttribute('aria-live', 'polite')
    target.append(voice(), el('h2', 'Incoming chat'), el('p', 'Only messages received while this view is open. Leaving clears the list.'), messages)
}

function toggle(checked: boolean) {
    const field = el('input')
    field.type = 'checkbox'
    field.checked = checked
    return field
}

function limit(value: number, max: number) {
    const field = input(4, 'number', String(value))
    field.min = '0'
    field.max = String(max)
    return field
}

async function settings(target: HTMLElement) {
    const current = await request<Settings>('settings')
    const motd = input(256, 'text', current.motd)
    const maintenanceMessage = input(256, 'text', current.maintenanceMessage)
    motd.required = false
    maintenanceMessage.required = current.maintenance
    const maintenance = toggle(current.maintenance)
    maintenance.onchange = () => { maintenanceMessage.required = maintenance.checked }
    const signups = toggle(current.signupsOpen)
    const maxPlayers = limit(current.limits.maxPlayers, 4096)
    const maxRooms = limit(current.limits.maxRooms, 2048)
    target.append(form('Save settings', [
        label('Message of the day', motd), label('Allow new accounts', signups),
        el('h2', 'Capacity'), el('p', 'Use zero for no limit.'),
        block('columns', label('Max players', maxPlayers), label('Max games', maxRooms)),
        el('h2', 'Maintenance'), label('Maintenance mode', maintenance), label('Maintenance message', maintenanceMessage)
    ], async () => {
        await request('settings', {
            motd: motd.value, maintenance: maintenance.checked, maintenanceMessage: maintenanceMessage.value, signupsOpen: signups.checked,
            limits: { maxPlayers: maxPlayers.valueAsNumber, maxRooms: maxRooms.valueAsNumber }
        }, 'PATCH')
        say('Settings saved.')
    }))
}

const views: Record<View, (target: HTMLElement) => Promise<void>> = {
    Overview: overview, Games: games, Players: players, Reports: reports, Bans: bans, Log: log, 'Live chat': live, Settings: settings
}
// Clear sensitive views before a browser can put the document in its back cache.
window.addEventListener('pagehide', () => login())
window.addEventListener('pageshow', event => { if (event.persisted) void start() })
void start()
