using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using Newtonsoft.Json;
using Newtonsoft.Json.Linq;
using UnityEngine;
using UnityEngine.Rendering;

/// <summary>Drives the normal standalone login, room and tile controls in a disposable player copy.</summary>
public sealed class MixedDesktopSeat : MonoBehaviour {
    private static string output, roomFile, accountName, password;
    private static int peer, userId;
    private readonly HashSet<int> cutters = new HashSet<int>();
    private readonly Dictionary<int,string> roster = new Dictionary<int,string>();
    private string room, game, stage = "loading";
    private int seat = -1, clicks, acceptedClicks, lastTick = -1, pendingTile = -1;
    private bool sentReady, passed;
    private float actionAfter, lastProgress, deadline, nextFrame;
    private int frame;

    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.BeforeSceneLoad)]
    public static void Configure() {
        string[] args = Environment.GetCommandLineArgs();
        int at = Array.IndexOf(args, "--mixed-desktop-fixture");
        if (at < 0) return;
        var config = JObject.Parse(File.ReadAllText(args[at+1]));
        var api = new Uri((string)config["endpoint"]);
        if (api.Scheme != "ws" || api.Host != "127.0.0.1" || api.Port == 8081)
            throw new InvalidOperationException("A dedicated loopback server is required");
        peer = (int)config["peer"];
        if (Application.companyName != "Salasasa QA000"+peer)
            throw new InvalidOperationException("Separate QA player preferences are required");
        output = (string)config["output"];
        roomFile = (string)config["roomFile"];
        accountName = (string)config["name"];
        password = (string)config["password"];
        userId = (int)config["uid"];
        ConfigManager.BuildForSteam = false;
        ConfigManager.gameUrl = api.ToString().TrimEnd('/');
        ConfigManager.chatUrl = "ws://127.0.0.1:"+api.Port+"/unused-chat";
        ConfigManager.webApiUrl = ConfigManager.webUrl = "http://127.0.0.1:"+api.Port;
    }

    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    public static void Launch() {
        if (output == null) return;
        var chat = Resources.FindObjectsOfTypeAll<ChatManager>().FirstOrDefault(c=>c.gameObject.scene.IsValid());
        if (chat != null) chat.enabled = false;
        var driver = new GameObject(nameof(MixedDesktopSeat));
        DontDestroyOnLoad(driver);
        driver.AddComponent<MixedDesktopSeat>();
    }

    private void Save(string status) {
        string dest = Path.Combine(output,"unity-"+peer+".json");
        string tmp = dest+".tmp";
        File.WriteAllText(tmp,JsonConvert.SerializeObject(new {
            status,stage,peer,accountName,userId,room,game,seat,roster,clicks,acceptedClicks,
            cutters=cutters.OrderBy(i=>i).ToArray(),unity=Application.unityVersion,
            company=Application.companyName
        },Formatting.Indented));
        if (File.Exists(dest)) File.Replace(tmp,dest,null);
        else File.Move(tmp,dest);
    }

    private IEnumerator Start() {
        Application.runInBackground = true;
        Application.targetFrameRate = 18;
        QualitySettings.vSyncCount = 0;
        AudioListener.volume = 0;
        deadline = Time.realtimeSinceStartup + 350;
        stage = "connecting"; Save("running");
        while (NetworkManager.Instance == null || !NetworkManager.Instance.IsWebSocketOpen) yield return null;
        yield return new WaitForSecondsRealtime(.7f);
        NetworkManager.Instance.GetWebSocket().OnMessage += Receive;
        NetworkManager.Instance.Login(accountName,password,false,"username");
        stage = "authenticating"; Save("running");
        while (UserDataManager.Instance == null || UserDataManager.Instance.UserId != userId) yield return null;
        stage = "authenticated"; Save("running");
        Capture("unity-"+peer+"-lobby");
        while (!File.Exists(roomFile)) yield return null;
        room = File.ReadAllText(roomFile).Trim();
        RoomNetworkManager.Instance.JoinRoom(room,"");
        stage = "joining"; Save("running");
        while (UserDataManager.Instance.RoomId != room) yield return null;
        stage = "seated"; Save("running");
    }

    private void Receive(byte[] data) {
        var msg=JObject.Parse(Encoding.UTF8.GetString(data));
        var ri=msg["room_info"];
        if (room!=null && (string)ri?["room_id"]==room && (ri["player_list"] as JArray)?.Count==4 && !sentReady) {
            RoomNetworkManager.Instance.SetReady(room,true);
            sentReady=true;
        }
        var gi=msg["game_info"];
        if (gi!=null) {
            game=(string)gi["gamestate_id"];
            foreach (var player in gi["players_info"]) {
                int idx=(int)player["player_index"];
                roster[idx]=(string)player["username"];
                if (roster[idx]==accountName) seat=idx;
            }
            stage="playing"; actionAfter=Time.realtimeSinceStartup+1.1f; Save("running");
        }
        var action=msg["do_action_info"];
        if (action?["action_list"] is JArray acts && acts.Values<string>().Contains("cut")) {
            int actor=(int)action["action_player"];
            cutters.Add(actor);
            if (actor==seat && pendingTile>=0 && (int?)action["cut_tile"]==pendingTile) {
                acceptedClicks++; pendingTile=-1;
            }
        }
    }

    private void Update() {
        if (passed || deadline==0) return;
        var now=Time.realtimeSinceStartup;
        if (File.Exists(Path.Combine(output,"stop"))) { Application.Quit(); return; }
        if (now>deadline) { Save("timeout"); Application.Quit(2); return; }
        if (now>lastProgress+4f) { Save("running"); lastProgress=now; }
        if (game==null) return;
        if (now>=nextFrame && frame<110) {
            Capture($"unity-{peer}-frame-{frame++:D4}");
            nextFrame=now+.22f;
        }
        if (now<actionAfter) return;
        var mgr=NormalGameStateManager.Instance;
        if (mgr==null || mgr.allowActionList==null) return;
        if (cutters.Count==4 && acceptedClicks>0 && roster.Count==4) {
            passed=true; StartCoroutine(Finish()); return;
        }
        if (mgr.LastAskActionTick==lastTick) return;
        if (mgr.allowActionList.Contains("cut")) {
            var card=FindObjectsByType<TileCard>(FindObjectsInactive.Exclude,FindObjectsSortMode.None)
                     .Where(c=>c.IsSelectableForCut()).OrderByDescending(c=>c.currentGetTile).FirstOrDefault();
            if(card==null) return;
            lastTick=mgr.LastAskActionTick; pendingTile=card.tileId; clicks++;
            card.TriggerClick();
        } else if (mgr.allowActionList.Contains("pass")) {
            lastTick=mgr.LastAskActionTick;
            GameStateNetworkManager.Instance.SendAction("pass",mgr.currentAskCutTileId);
        } else return;
        actionAfter=now+1f; Save("running");
    }

    // A hidden native window has no desktop back buffer. Submit the active scene's
    // camera and root overlays to an offscreen render target for reproducible frames.
    private void Capture(string name) {
        var camera=Camera.main;
        if(camera==null) return;
        var canvases=FindObjectsByType<Canvas>(FindObjectsInactive.Exclude,FindObjectsSortMode.None)
            .Where(c=>c.isRootCanvas && c.renderMode==RenderMode.ScreenSpaceOverlay)
            .Select(c=>new {canvas=c,camera=c.worldCamera,distance=c.planeDistance}).ToArray();
        const int width=880,height=500;
        var target=RenderTexture.GetTemporary(width,height,24,RenderTextureFormat.ARGB32);
        var previous=RenderTexture.active;
        var pixels=new Texture2D(width,height,TextureFormat.RGB24,false);
        try {
            foreach(var saved in canvases) {
                saved.canvas.renderMode=RenderMode.ScreenSpaceCamera;
                saved.canvas.worldCamera=camera; saved.canvas.planeDistance=camera.nearClipPlane+.1f;
            }
            Canvas.ForceUpdateCanvases();
            RenderPipeline.SubmitRenderRequest(camera,new RenderPipeline.StandardRequest{destination=target});
            RenderTexture.active=target;
            pixels.ReadPixels(new Rect(0,0,width,height),0,0); pixels.Apply();
            if(pixels.GetPixels32().Count(p=>p.r>8 || p.g>8 || p.b>8)>5000)
                File.WriteAllBytes(Path.Combine(output,name+".png"),pixels.EncodeToPNG());
        } finally {
            foreach(var saved in canvases) {
                saved.canvas.renderMode=RenderMode.ScreenSpaceOverlay;
                saved.canvas.worldCamera=saved.camera; saved.canvas.planeDistance=saved.distance;
            }
            Canvas.ForceUpdateCanvases(); RenderTexture.active=previous;
            RenderTexture.ReleaseTemporary(target); Destroy(pixels);
        }
    }

    private IEnumerator Finish() {
        stage="capturing"; Save("running");
        yield return new WaitForSecondsRealtime(.6f);
        string image=Path.Combine(output,"unity-"+peer+".png");
        Capture("unity-"+peer);
        if (!File.Exists(image)) { Save("capture-failed"); Application.Quit(2); yield break; }
        stage="verified"; Save("passed");
        while (!File.Exists(Path.Combine(output,"stop"))) yield return new WaitForSecondsRealtime(.2f);
        Application.Quit();
    }
}
