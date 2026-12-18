package com.example.aca.engine

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityNodeInfo
import com.example.aca.aca.AcaContainer
import com.example.aca.model.ActionResult
import com.example.aca.model.ActionStatus
import com.example.aca.model.RectBounds
import com.example.aca.model.ScreenDump
import com.example.aca.model.UiNodeSnapshot
import com.example.aca.service.AcaAccessibilityService
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class AccessibilityEngine(
  private val context: Context,
  private val screenEngine: ScreenEngine,
) {
  data class NodeMatch(
    val snapshot: UiNodeSnapshot,
    val nodeInfo: AccessibilityNodeInfo,
  )

  fun isServiceEnabled(): Boolean {
    if (AcaAccessibilityService.getInstance() != null) return true
    val expected = ComponentName(context, AcaAccessibilityService::class.java).flattenToString()
    val enabledServices =
      Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?: return false
    val splitter = TextUtils.SimpleStringSplitter(':')
    splitter.setString(enabledServices)
    while (splitter.hasNext()) {
      val component = splitter.next()
      if (component.equals(expected, ignoreCase = true)) return true
    }
    return false
  }

  fun captureScreenDump(): ActionResult {
    val service =
      AcaAccessibilityService.getInstance()
        ?: return ActionResult(
          success = false,
          action = "inspect_screen",
          status = ActionStatus.SERVICE_DISCONNECTED,
          message = "Accessibility service is not connected. Enable ACA Automation Engine in Android Accessibility settings.",
          errorCode = "accessibility_service_disconnected",
        )

    val rootNode =
      service.getActiveRootNode()
        ?: return ActionResult(
          success = false,
          action = "inspect_screen",
          status = ActionStatus.FAILED,
          message = "No active window root is currently available.",
          errorCode = "no_active_window",
        )

    val dump = buildScreenDump(rootNode, screenEngine)
    _latestDump.value = dump
    return ActionResult(
      success = true,
      action = "inspect_screen",
      status = ActionStatus.VERIFIED,
      message = "Captured visible UI hierarchy (${dump.totalNodes} nodes)",
      verified = true,
      data = dump.toJson(includeFullTree = true),
    )
  }

  fun findElements(
    query: String,
    by: String = "any",
    exact: Boolean = false,
  ): ActionResult {
    val service =
      AcaAccessibilityService.getInstance()
        ?: return serviceDisconnected("find_elements")
    val root = service.getActiveRootNode() ?: return noActiveWindow("find_elements")
    val dump = buildScreenDump(root, screenEngine)
    _latestDump.value = dump

    val matches = mutableListOf<UiNodeSnapshot>()
    dump.root?.let { collectMatchingSnapshots(it, query, by.lowercase(), exact, matches) }

    val arr = JSONArray()
    matches.forEach { arr.put(it.toJson(includeChildren = false)) }
    val data =
      JSONObject().apply {
        put("query", query)
        put("by", by)
        put("count", matches.size)
        put("elements", arr)
      }
    return ActionResult(
      success = true,
      action = "find_elements",
      status = ActionStatus.VERIFIED,
      message = "Found ${matches.size} matching element(s)",
      verified = true,
      data = data,
    )
  }

  suspend fun clickElement(identifier: String, by: String = "any", longPress: Boolean = false): ActionResult {
    val actionName = if (longPress) "long_press_element" else "click_element"
    val service =
      AcaAccessibilityService.getInstance()
        ?: return serviceDisconnected(actionName)
    val root = service.getActiveRootNode() ?: return noActiveWindow(actionName)
    val preHash = computeHierarchyHash(root)
    val prePackage = root.packageName?.toString().orEmpty()

    val match =
      resolveNode(root, identifier, by.lowercase())
        ?: return ActionResult(
          success = false,
          action = actionName,
          status = ActionStatus.FAILED,
          message = "No visible UI element matched '$identifier' (by=$by)",
          verified = false,
          errorCode = "element_not_found",
        )

    val actionTarget = findActionableTarget(match.nodeInfo, longPress)
    val actionFlag =
      if (longPress) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
    val accepted = actionTarget.performAction(actionFlag)
    if (!accepted) {
      return ActionResult(
        success = false,
        action = actionName,
        status = ActionStatus.FAILED,
        message = "Android rejected semantic action on element '${match.snapshot.nodeId}'",
        verified = false,
        errorCode = "action_rejected",
        data = JSONObject().put("element", match.snapshot.toJson(includeChildren = false)),
      )
    }

    val verified = awaitUiChange(service, preHash, prePackage, timeoutMs = 450L)
    return ActionResult(
      success = true,
      action = actionName,
      status = if (verified) ActionStatus.VERIFIED else ActionStatus.DISPATCHED,
      message =
        if (verified) "Element action dispatched and UI change verified"
        else "Element action dispatched; no immediate hierarchy change detected",
      verified = verified,
      data = JSONObject().put("element", match.snapshot.toJson(includeChildren = false)),
    )
  }

  suspend fun typeText(
    text: String,
    identifier: String? = null,
    by: String = "any",
  ): ActionResult {
    val service =
      AcaAccessibilityService.getInstance()
        ?: return serviceDisconnected("type_text")
    val root = service.getActiveRootNode() ?: return noActiveWindow("type_text")

    val targetNode: AccessibilityNodeInfo =
      if (!identifier.isNullOrBlank()) {
        resolveNode(root, identifier, by.lowercase())?.nodeInfo
          ?: return ActionResult(
            success = false,
            action = "type_text",
            status = ActionStatus.FAILED,
            message = "Target input '$identifier' not found",
            verified = false,
            errorCode = "element_not_found",
          )
      } else {
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
          ?: findFirstEditable(root)
          ?: return ActionResult(
            success = false,
            action = "type_text",
            status = ActionStatus.FAILED,
            message = "No focused or editable field found on screen",
            verified = false,
            errorCode = "no_editable_field",
          )
      }

    if (!targetNode.isEditable) {
      return ActionResult(
        success = false,
        action = "type_text",
        status = ActionStatus.FAILED,
        message = "Matched element is not editable",
        verified = false,
        errorCode = "not_editable",
      )
    }

    targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    val args =
      Bundle().apply {
        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
      }
    val accepted = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    if (!accepted) {
      return ActionResult(
        success = false,
        action = "type_text",
        status = ActionStatus.FAILED,
        message = "Android rejected ACTION_SET_TEXT on target field",
        verified = false,
        errorCode = "set_text_rejected",
      )
    }

    delay(180L)
    val verified =
      if (targetNode.isPassword) {
        // Never read back password field content; rely on action acceptance + refreshed length check if needed
        false
      } else {
        targetNode.refresh()
        targetNode.text?.toString() == text
      }

    return ActionResult(
      success = true,
      action = "type_text",
      status = if (verified) ActionStatus.VERIFIED else ActionStatus.DISPATCHED,
      message =
        if (verified) "Text entered and verified in field"
        else "Text entry dispatched (password or dynamic field could not be verified directly)",
      verified = verified,
      data =
        JSONObject().apply {
          put("length", text.length)
          put("is_password_field", targetNode.isPassword)
        },
    )
  }

  suspend fun scrollContainer(direction: String, identifier: String? = null): ActionResult {
    val service =
      AcaAccessibilityService.getInstance()
        ?: return serviceDisconnected("scroll")
    val root = service.getActiveRootNode() ?: return noActiveWindow("scroll")
    val preHash = computeHierarchyHash(root)
    val prePackage = root.packageName?.toString().orEmpty()

    val scrollableNode =
      if (!identifier.isNullOrBlank()) {
        resolveNode(root, identifier, "any")?.nodeInfo
      } else {
        findFirstScrollable(root)
      }
        ?: return ActionResult(
          success = false,
          action = "scroll",
          status = ActionStatus.FAILED,
          message = "No scrollable container found on active screen",
          verified = false,
          errorCode = "no_scrollable_container",
        )

    val actionId =
      when (direction.lowercase()) {
        "down", "forward", "right" -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        "up", "backward", "left" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
      }
    val accepted = scrollableNode.performAction(actionId)
    if (!accepted) {
      return ActionResult(
        success = false,
        action = "scroll",
        status = ActionStatus.FAILED,
        message = "Scrollable container rejected scroll '$direction' (may be at boundary)",
        verified = false,
        errorCode = "scroll_rejected",
      )
    }

    val verified = awaitUiChange(service, preHash, prePackage, timeoutMs = 400L)
    return ActionResult(
      success = true,
      action = "scroll",
      status = if (verified) ActionStatus.VERIFIED else ActionStatus.DISPATCHED,
      message =
        if (verified) "Scrolled '$direction' and verified UI update"
        else "Scroll '$direction' dispatched; no immediate hierarchy delta observed",
      verified = verified,
      data = JSONObject().put("direction", direction.lowercase()),
    )
  }

  suspend fun performSystemNavigation(actionName: String): ActionResult {
    val service =
      AcaAccessibilityService.getInstance()
        ?: return serviceDisconnected(actionName)
    val globalAction =
      when (actionName.lowercase()) {
        "back" -> AccessibilityService.GLOBAL_ACTION_BACK
        "home" -> AccessibilityService.GLOBAL_ACTION_HOME
        "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
        "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
        "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
        else ->
          return ActionResult(
            success = false,
            action = actionName,
            status = ActionStatus.FAILED,
            message = "Unsupported global action: $actionName",
            errorCode = "unsupported_action",
          )
      }

    val preRoot = service.getActiveRootNode()
    val preHash = preRoot?.let { computeHierarchyHash(it) }.orEmpty()
    val prePkg = preRoot?.packageName?.toString().orEmpty()

    val accepted = service.performGlobalAction(globalAction)
    if (!accepted) {
      return ActionResult(
        success = false,
        action = actionName,
        status = ActionStatus.FAILED,
        message = "System rejected global action '$actionName'",
        verified = false,
        errorCode = "global_action_rejected",
      )
    }

    val verified = awaitUiChange(service, preHash, prePkg, timeoutMs = 500L)
    return ActionResult(
      success = true,
      action = actionName,
      status = if (verified) ActionStatus.VERIFIED else ActionStatus.DISPATCHED,
      message =
        if (verified) "Global action '$actionName' executed and screen transition verified"
        else "Global action '$actionName' dispatched",
      verified = verified,
    )
  }

  suspend fun awaitUiChange(
    service: AcaAccessibilityService,
    previousHash: String,
    previousPackage: String,
    timeoutMs: Long = 450L,
  ): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
      delay(90L)
      val currentRoot = service.getActiveRootNode() ?: continue
      val currentPkg = currentRoot.packageName?.toString().orEmpty()
      if (currentPkg.isNotEmpty() && currentPkg != previousPackage) return true
      val currentHash = computeHierarchyHash(currentRoot)
      if (currentHash != previousHash) return true
    }
    return false
  }

  fun currentHierarchyHash(): String {
    val root = AcaAccessibilityService.getInstance()?.getActiveRootNode() ?: return ""
    return computeHierarchyHash(root)
  }

  fun currentForegroundPackage(): String {
    val activePkg = AcaAccessibilityService.getInstance()?.getActiveRootNode()?.packageName?.toString()
    if (!activePkg.isNullOrBlank()) return activePkg
    return _foregroundPackage.value
  }

  private fun findActionableTarget(
    node: AccessibilityNodeInfo,
    longPress: Boolean,
  ): AccessibilityNodeInfo {
    var cursor: AccessibilityNodeInfo? = node
    var steps = 0
    while (cursor != null && steps < 6) {
      val matches = if (longPress) cursor.isLongClickable else cursor.isClickable
      if (matches) return cursor
      cursor = cursor.parent
      steps++
    }
    return node
  }

  private fun resolveNode(
    root: AccessibilityNodeInfo,
    identifier: String,
    by: String,
  ): NodeMatch? {
    var counter = 0
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    while (queue.isNotEmpty() && counter < MAX_TRAVERSAL_NODES) {
      val current = queue.removeFirst()
      val nodeId = "n_$counter"
      counter++
      val snap = toSnapshot(nodeId, current, emptyList())
      val matched =
        when (by) {
          "node_id" -> nodeId.equals(identifier, ignoreCase = true)
          "resource_id", "id" ->
            snap.resourceId?.equals(identifier, ignoreCase = true) == true ||
              snap.resourceId?.endsWith(":id/$identifier", ignoreCase = true) == true
          "text" -> snap.text?.contains(identifier, ignoreCase = true) == true
          "content_description", "desc" ->
            snap.contentDescription?.contains(identifier, ignoreCase = true) == true
          else ->
            nodeId.equals(identifier, ignoreCase = true) ||
              snap.resourceId?.equals(identifier, ignoreCase = true) == true ||
              snap.resourceId?.endsWith(":id/$identifier", ignoreCase = true) == true ||
              snap.text?.equals(identifier, ignoreCase = true) == true ||
              snap.contentDescription?.equals(identifier, ignoreCase = true) == true ||
              snap.text?.contains(identifier, ignoreCase = true) == true ||
              snap.contentDescription?.contains(identifier, ignoreCase = true) == true
        }
      if (matched && snap.visibleToUser) {
        return NodeMatch(snap, current)
      }
      for (i in 0 until current.childCount) {
        current.getChild(i)?.let { queue.add(it) }
      }
    }
    return null
  }

  private fun collectMatchingSnapshots(
    node: UiNodeSnapshot,
    query: String,
    by: String,
    exact: Boolean,
    out: MutableList<UiNodeSnapshot>,
  ) {
    fun strMatch(candidate: String?): Boolean {
      if (candidate == null) return false
      return if (exact) candidate.equals(query, ignoreCase = true)
      else candidate.contains(query, ignoreCase = true)
    }

    val hit =
      when (by) {
        "node_id" -> node.nodeId.equals(query, ignoreCase = true)
        "resource_id", "id" -> strMatch(node.resourceId)
        "text" -> strMatch(node.text)
        "content_description", "desc" -> strMatch(node.contentDescription)
        "clickable" -> node.clickable && (query.isBlank() || strMatch(node.text) || strMatch(node.contentDescription))
        "editable" -> node.editable && (query.isBlank() || strMatch(node.text) || strMatch(node.contentDescription))
        else ->
          node.nodeId.equals(query, ignoreCase = true) ||
            strMatch(node.text) ||
            strMatch(node.contentDescription) ||
            strMatch(node.resourceId)
      }
    if (hit) out.add(node)
    node.children.forEach { collectMatchingSnapshots(it, query, by, exact, out) }
  }

  private fun findFirstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    var visited = 0
    while (queue.isNotEmpty() && visited < MAX_TRAVERSAL_NODES) {
      val node = queue.removeFirst()
      visited++
      if (node.isEditable && node.isVisibleToUser && node.isEnabled) return node
      for (i in 0 until node.childCount) {
        node.getChild(i)?.let { queue.add(it) }
      }
    }
    return null
  }

  private fun findFirstScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    var visited = 0
    while (queue.isNotEmpty() && visited < MAX_TRAVERSAL_NODES) {
      val node = queue.removeFirst()
      visited++
      if (node.isScrollable && node.isVisibleToUser) return node
      for (i in 0 until node.childCount) {
        node.getChild(i)?.let { queue.add(it) }
      }
    }
    return null
  }

  private fun serviceDisconnected(action: String) =
    ActionResult(
      success = false,
      action = action,
      status = ActionStatus.SERVICE_DISCONNECTED,
      message = "Accessibility service is disconnected",
      errorCode = "accessibility_service_disconnected",
    )

  private fun noActiveWindow(action: String) =
    ActionResult(
      success = false,
      action = action,
      status = ActionStatus.FAILED,
      message = "No active window root available",
      errorCode = "no_active_window",
    )

  companion object {
    private const val MAX_TRAVERSAL_NODES = 600
    private const val MAX_DEPTH = 24

    private val _serviceConnected = MutableStateFlow(false)
    val serviceConnected: StateFlow<Boolean> = _serviceConnected.asStateFlow()

    private val _foregroundPackage = MutableStateFlow("")
    val foregroundPackage: StateFlow<String> = _foregroundPackage.asStateFlow()

    private val _latestDump = MutableStateFlow<ScreenDump?>(null)
    val latestDump: StateFlow<ScreenDump?> = _latestDump.asStateFlow()

    fun notifyServiceStateChanged(connected: Boolean) {
      _serviceConnected.value = connected
    }

    fun updateForegroundPackage(pkg: String, windowClass: String) {
      _foregroundPackage.value = pkg
    }

    fun onUiMutated(service: AcaAccessibilityService) {
      val root = service.getActiveRootNode() ?: return
      val container = AcaContainer.getIfInitialized() ?: return
      val dump = buildScreenDump(root, container.screenEngine)
      val previousHash = _latestDump.value?.hierarchyHash
      _latestDump.value = dump
      if (previousHash != dump.hierarchyHash) {
        container.stateManager.emitEvent(
          "screen_changed",
          JSONObject().apply {
            put("package_name", dump.packageName)
            put("hierarchy_hash", dump.hierarchyHash)
            put("total_nodes", dump.totalNodes)
            put("interactive_count", dump.interactiveNodes.size)
          },
        )
      }
    }

    fun buildScreenDump(root: AccessibilityNodeInfo, screenEngine: ScreenEngine): ScreenDump {
      val metrics = screenEngine.getMetrics()
      val interactive = mutableListOf<UiNodeSnapshot>()
      val counter = intArrayOf(0)
      val tree = traverse(root, depth = 0, counter = counter, interactiveOut = interactive)
      val hash = computeHierarchyHash(root)
      return ScreenDump(
        timestampMs = System.currentTimeMillis(),
        packageName = root.packageName?.toString().orEmpty(),
        windowClassName = root.className?.toString().orEmpty(),
        widthPx = metrics.widthPx,
        heightPx = metrics.heightPx,
        orientation = metrics.orientation,
        hierarchyHash = hash,
        totalNodes = counter[0],
        root = tree,
        interactiveNodes = interactive,
      )
    }

    private fun traverse(
      node: AccessibilityNodeInfo,
      depth: Int,
      counter: IntArray,
      interactiveOut: MutableList<UiNodeSnapshot>,
    ): UiNodeSnapshot? {
      if (depth > MAX_DEPTH || counter[0] >= MAX_TRAVERSAL_NODES) return null
      val nodeId = "n_${counter[0]}"
      counter[0]++

      val children = mutableListOf<UiNodeSnapshot>()
      for (i in 0 until node.childCount) {
        val child = node.getChild(i) ?: continue
        traverse(child, depth + 1, counter, interactiveOut)?.let { children.add(it) }
      }
      val snap = toSnapshot(nodeId, node, children)
      if (
        snap.visibleToUser &&
          (snap.clickable || snap.longClickable || snap.editable || snap.scrollable || !snap.text.isNullOrBlank())
      ) {
        interactiveOut.add(snap.copy(children = emptyList()))
      }
      return snap
    }

    private fun toSnapshot(
      nodeId: String,
      node: AccessibilityNodeInfo,
      children: List<UiNodeSnapshot>,
    ): UiNodeSnapshot {
      val rect = Rect()
      node.getBoundsInScreen(rect)
      val isPwd = node.isPassword
      val safeText =
        if (isPwd) {
          if (!node.text.isNullOrEmpty()) "[REDACTED_PASSWORD]" else null
        } else {
          node.text?.toString()?.takeIf { it.isNotEmpty() }?.take(300)
        }
      val safeDesc = node.contentDescription?.toString()?.takeIf { it.isNotEmpty() }?.take(200)
      return UiNodeSnapshot(
        nodeId = nodeId,
        className = node.className?.toString().orEmpty(),
        packageName = node.packageName?.toString().orEmpty(),
        text = safeText,
        contentDescription = safeDesc,
        resourceId = node.viewIdResourceName,
        bounds = RectBounds(rect.left, rect.top, rect.right, rect.bottom),
        clickable = node.isClickable,
        longClickable = node.isLongClickable,
        editable = node.isEditable,
        scrollable = node.isScrollable,
        checkable = node.isCheckable,
        checked = node.isChecked,
        focused = node.isFocused,
        enabled = node.isEnabled,
        visibleToUser = node.isVisibleToUser,
        passwordRedacted = isPwd,
        children = children,
      )
    }

    fun computeHierarchyHash(root: AccessibilityNodeInfo): String {
      val digest = MessageDigest.getInstance("SHA-256")
      val sb = StringBuilder(512)
      val queue = ArrayDeque<AccessibilityNodeInfo>()
      queue.add(root)
      var count = 0
      val rect = Rect()
      while (queue.isNotEmpty() && count < 150) {
        val n = queue.removeFirst()
        count++
        n.getBoundsInScreen(rect)
        sb.append(n.className).append('|')
          .append(n.viewIdResourceName.orEmpty()).append('|')
          .append(if (n.isPassword) "*" else n.text?.toString()?.take(32).orEmpty()).append('|')
          .append(rect.left).append(',').append(rect.top).append(',')
          .append(rect.right).append(',').append(rect.bottom).append(';')
        for (i in 0 until n.childCount) {
          n.getChild(i)?.let { queue.add(it) }
        }
      }
      val hashBytes = digest.digest(sb.toString().toByteArray(StandardCharsets.UTF_8))
      return hashBytes.take(8).joinToString("") { "%02x".format(it) }
    }
  }
}
